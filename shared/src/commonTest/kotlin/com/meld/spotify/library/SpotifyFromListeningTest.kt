package com.meld.spotify.library

import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyArtistOverview
import com.meld.spotify.SpotifyError
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 24L * 60 * 60 * 1000
private const val MINUTE = 60_000L

// 2026-12-02, in days since 1970.
private const val TODAY = 20_789L

private fun artist(name: String) = SpotifyArtist(name.lowercase().replace(" ", ""), "spotify:artist:${name.lowercase()}", name)

private fun album(
    id: String,
    released: String?,
) = SpotifyAlbum(id, "spotify:album:$id", "Album $id", releaseDate = released)

private class Spotify {
    val pages = HashMap<String, SpotifyArtistOverview>()
    val searched = mutableListOf<String>()
    val opened = mutableListOf<String>()
    var failing = emptySet<String>()
    var played = listOf<ListenedArtist>()
    var day = TODAY

    fun has(
        name: String,
        related: List<String> = emptyList(),
        albums: List<SpotifyAlbum> = emptyList(),
    ) {
        pages[artist(name).id] = SpotifyArtistOverview(artist(name), emptyList(), related.map(::artist), albums)
    }

    val rows =
        SpotifyFromListening(
            listened = { played },
            findArtist = { name ->
                searched += name
                if (name in failing) throw SpotifyError.Unavailable(503)
                pages[artist(name).id]?.artist
            },
            artist = { id ->
                opened += id
                pages.getValue(id)
            },
            now = { day * DAY + 12 * 60 * MINUTE },
        )
}

class SpotifyFromListeningTest {
    @Test
    fun whoWasPlayedLatelyComesBeforeWhoWasPlayedAsMuchOverTheMonths() {
        val ranked =
            rankListenedArtists(
                recent = mapOf("Lately" to 60 * MINUTE),
                longer = mapOf("Steady" to 200 * MINUTE, "Lately" to 90 * MINUTE, "Once" to 4 * MINUTE, "" to 500 * MINUTE),
            )
        // 90 + 3 x 60 against 200; a few minutes of someone, and a song with no artist, are not a taste.
        assertEquals(listOf("Lately", "Steady"), ranked.map { it.name })
        assertTrue(rankListenedArtists(emptyMap(), emptyMap()).isEmpty())
    }

    @Test
    fun aNewUserHasNoRowsAndSpotifyIsNotAsked() =
        runTest {
            val spotify = Spotify()
            assertTrue(spotify.rows.shelves().isEmpty())
            assertTrue(spotify.searched.isEmpty())
        }

    @Test
    fun artistsLikeTheOneOfTheDayAreSuggestedWithoutThoseAlreadyPlayed() =
        runTest {
            val spotify = Spotify()
            spotify.played = listOf("Muse", "Gorillaz", "Blur").mapIndexed { index, name -> ListenedArtist(name, 100.0 - index) }
            spotify.has("Muse", related = listOf("Radiohead", "GORILLAZ", "Placebo", "Keane"))
            spotify.has("Gorillaz", related = listOf("Blur", "Beck", "Air", "Moby"))
            spotify.has("Blur", related = listOf("Pulp", "Oasis"))

            // One artist a day, in turn; who the user plays already is not a suggestion, however Spotify writes the name.
            val subjects =
                (0..2).map { offset ->
                    spotify.day = TODAY + offset
                    spotify.rows.shelves().single { it.key == SpotifyHomeShelf.LIKE_LISTENED }
                }
            val byDay = subjects.associate { it.subject to it.entries.map { entry -> entry.name } }
            assertEquals(listOf("Radiohead", "Placebo", "Keane"), byDay["Muse"])
            assertEquals(listOf("Beck", "Air", "Moby"), byDay["Gorillaz"])
            // Blur has two to suggest, too few for a row: the next artist's row is shown that day.
            assertEquals(setOf("Muse", "Gorillaz"), byDay.keys)
            assertTrue(subjects.all { shelf -> shelf.entries.all { it.kind == SpotifyLibraryEntryKind.ARTIST } })
        }

    @Test
    fun whatTheArtistsPlayedReleasedLatelyIsARowNewestFirst() =
        runTest {
            val spotify = Spotify()
            spotify.played = listOf(ListenedArtist("Muse", 9.0), ListenedArtist("Gorillaz", 5.0))
            spotify.has(
                "Muse",
                albums = listOf(album("old", "2019-03-01T00:00:00Z"), album("m1", "2026-10-20T00:00:00Z"), album("year", "2026"), album("m2", "2026-11-28")),
            )
            spotify.has("Gorillaz", albums = listOf(album("g1", "2026-11-05T00:00:00Z"), album("m1", "2026-10-20T00:00:00Z"), album("limit", "2026-08-01")))

            val row = spotify.rows.shelves().single()
            assertEquals(SpotifyHomeShelf.NEW_FROM_LISTENED, row.key)
            // Within 120 days, a release known only by its year left out, an album of both artists once.
            assertEquals(listOf("m2", "g1", "m1"), row.entries.map { it.id })
            // The artist's name where Spotify's list of releases does not carry one.
            assertEquals(listOf("Muse", "Gorillaz", "Muse"), row.entries.map { it.detail })

            // A hundred days on only one of them is still new, and fewer than three are not a row.
            spotify.day = TODAY + 100
            assertTrue(spotify.rows.shelves().isEmpty())
        }

    @Test
    fun anArtistSpotifyDoesNotHaveOrCannotGiveIsSkippedAndWhatWasReadIsKeptForADay() =
        runTest {
            val spotify = Spotify()
            spotify.played = listOf("Local Band", "Down", "Muse").map { ListenedArtist(it, 1.0) }
            spotify.has("Muse", related = listOf("A", "B", "C"))
            spotify.has("Down", related = listOf("D", "E", "F"))
            spotify.failing = setOf("Down")

            assertEquals(listOf("Muse"), spotify.rows.shelves().map { it.subject })
            assertEquals(setOf("Local Band", "Down", "Muse"), spotify.searched.toSet())

            // Asked again only for the one that failed; the name Spotify does not know is remembered as that.
            spotify.failing = emptySet()
            spotify.rows.shelves()
            assertEquals(4, spotify.searched.size)
            assertEquals("Down", spotify.searched.last())
            assertEquals(setOf("muse", "down"), spotify.opened.toSet())
            assertEquals(2, spotify.opened.size)

            // The next day everything is read again.
            spotify.day = TODAY + 1
            spotify.rows.shelves()
            assertEquals(7, spotify.searched.size)
        }

    @Test
    fun onlyTheMostPlayedAreLookedUp() =
        runTest {
            val spotify = Spotify()
            spotify.played = (1..20).map { ListenedArtist("Artist $it", 100.0 - it) }
            spotify.rows.shelves()
            assertEquals((1..6).map { "Artist $it" }.toSet(), spotify.searched.toSet())
            assertEquals(6, spotify.searched.size)
        }

    @Test
    fun aReleaseDateIsReadToTheDay() {
        assertEquals(0L, album("a", "1970-01-01").releasedAt())
        assertEquals(TODAY * DAY, album("a", "2026-12-02T00:00:00Z").releasedAt())
        assertEquals(19_782L * DAY, album("a", "2024-02-29").releasedAt())
        assertNull(album("a", "2026").releasedAt())
        assertNull(album("a", null).releasedAt())
        assertEquals("beyonce", "Beyoncé".comparable().replace("é", "e"))
        assertEquals("acdc", "AC/DC".comparable())
    }
}
