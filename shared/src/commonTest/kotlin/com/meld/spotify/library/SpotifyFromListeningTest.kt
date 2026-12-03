package com.meld.spotify.library

import com.meld.spotify.SpotifyTrack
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

private fun track(
    id: String,
    playable: Boolean? = null,
) = SpotifyTrack(id, "spotify:track:$id", "Track $id", emptyList(), null, 180_000, false, playable = playable)

private class Spotify {
    val pages = HashMap<String, SpotifyArtistOverview>()
    var songs = listOf<PlayedSong>()
    var likes = listOf<SpotifyTrack>()
    var heardHere = setOf<String>()
    val likesAsked = mutableListOf<Int>()
    val searched = mutableListOf<String>()
    val opened = mutableListOf<String>()
    var failing = emptySet<String>()

    /** The albums Spotify finds by name, as "artist/album", and what it was asked for. */
    val albumsByName = HashMap<String, SpotifyAlbum>()
    val albumsAsked = mutableListOf<String>()
    var played = listOf<ListenedArtist>()
    var day = TODAY

    fun has(
        name: String,
        related: List<String> = emptyList(),
        albums: List<SpotifyAlbum> = emptyList(),
        top: Int = 0,
    ) {
        val id = artist(name).id
        pages[id] = SpotifyArtistOverview(artist(name), List(top) { track("$id$it") }, related.map(::artist), albums)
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
            played = { songs },
            likedTracks = { atMost ->
                likesAsked += atMost
                likes.take(atMost)
            },
            playedHere = { tracks -> tracks.map { it.id }.filterTo(hashSetOf()) { it in heardHere } },
            findAlbum = { name, artist ->
                albumsAsked += "$artist/$name"
                if (name in failing) throw SpotifyError.Unavailable(503)
                albumsByName["$artist/$name"]
            },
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

            val row = spotify.rows.shelves().single { it.key == SpotifyHomeShelf.NEW_FROM_LISTENED }
            // Within 120 days, a release known only by its year left out, an album of both artists once.
            assertEquals(listOf("m2", "g1", "m1"), row.entries.map { it.id })
            // The artist's name where Spotify's list of releases does not carry one.
            assertEquals(listOf("Muse", "Gorillaz", "Muse"), row.entries.map { it.detail })

            // A hundred days on only one of them is still new, and fewer than three are not a row.
            spotify.day = TODAY + 100
            assertTrue(spotify.rows.shelves().none { it.key == SpotifyHomeShelf.NEW_FROM_LISTENED })
        }

    @Test
    fun anArtistSpotifyDoesNotHaveOrCannotGiveIsSkippedAndWhatWasReadIsKeptForADay() =
        runTest {
            val spotify = Spotify()
            spotify.played = listOf("Local Band", "Down", "Muse").map { ListenedArtist(it, 1.0) }
            spotify.has("Muse", related = listOf("A", "B", "C"))
            spotify.has("Down", related = listOf("D", "E", "F"))
            spotify.failing = setOf("Down")

            assertEquals(listOf("Muse"), spotify.rows.shelves().mapNotNull { it.subject })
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
    fun theSpotifyLikesNeverPlayedHereAreAMixFromTheFirstDay() =
        runTest {
            val spotify = Spotify()
            // Nothing was listened to yet; too few likes are not a mix.
            spotify.likes = List(19) { track("l$it") }
            assertTrue(spotify.rows.shelves().isEmpty())

            spotify.likes = List(120) { track("l$it", playable = if (it == 3) false else null) }.filter { it.playable != false }
            spotify.heardHere = (0 until 120 step 2).mapTo(hashSetOf()) { "l$it" }
            val card = spotify.rows.shelves().single().also { assertEquals(SpotifyHomeShelf.MIXES, it.key) }.entries.single()
            assertEquals(SpotifyLibraryEntryKind.MIX, card.kind)
            // The row asks for no more of the likes than tells whether there is a mix to make.
            assertEquals(listOf(20), spotify.likesAsked.distinct())

            val mix = spotify.rows.mix(card.id)!!
            assertEquals(card.name, mix.title)
            assertEquals(50, mix.tracks.size)
            assertTrue(mix.tracks.none { it.id in spotify.heardHere })
            assertEquals(mix.tracks.size, mix.tracks.distinctBy { it.id }.size)
            // The same within the day, drawn anew the next.
            assertEquals(mix.tracks, spotify.rows.mix(card.id)!!.tracks)
            spotify.day = TODAY + 1
            assertTrue(mix.tracks != spotify.rows.mix(card.id)!!.tracks)
            assertNull(spotify.rows.mix("artist-nobody"))
        }

    @Test
    fun artistsThatBelongTogetherMakeOneMixWithSongsOfArtistsLikeThem() =
        runTest {
            val spotify = Spotify()
            spotify.played = listOf("Muse", "Gorillaz", "Radiohead", "Blur").mapIndexed { index, name -> ListenedArtist(name, 100.0 - index) }
            // Muse and Radiohead name each other; Gorillaz and Blur share two related artists; the pairs share nobody.
            spotify.has("Muse", related = listOf("Radiohead", "Placebo", "Keane"), top = 10)
            spotify.has("Radiohead", related = listOf("Muse", "Placebo", "Portishead"), top = 10)
            spotify.has("Gorillaz", related = listOf("Beck", "Air", "Moby"), top = 10)
            spotify.has("Blur", related = listOf("Beck", "Air", "Pulp"), top = 10)
            listOf("Placebo", "Keane", "Portishead", "Beck", "Air", "Moby", "Pulp").forEach { spotify.has(it, top = 10) }

            val cards = spotify.rows.shelves().single { it.key == SpotifyHomeShelf.MIXES }.entries
            // Led by the one played most, the other named under it.
            assertEquals(listOf("Muse mix" to "Radiohead", "Gorillaz mix" to "Blur"), cards.map { it.name to it.detail })

            val mix = spotify.rows.mix(cards.first().id)!!
            val byArtist = mix.tracks.groupingBy { it.id.dropLast(1) }.eachCount()
            // Five songs of each artist played; three of each artist like them, who is related to both first.
            assertEquals(mapOf("muse" to 5, "radiohead" to 5, "placebo" to 3, "keane" to 3, "portishead" to 3), byArtist)
            assertEquals("Muse mix", mix.title)
        }

    @Test
    fun anAlbumOfWhichAFewSongsArePlayedOverAndOverIsOfferedWhole() =
        runTest {
            val spotify = Spotify()
            spotify.played = listOf(ListenedArtist("Muse", 9.0), ListenedArtist("Gorillaz", 5.0))
            spotify.has(
                "Muse",
                albums =
                    listOf(
                        album("abs", "2003-09-15").copy(name = "Absolution", type = "album"),
                        album("single", "2003-08-01").copy(name = "Time Is Running Out", type = "single"),
                        album("oos", "2001-06-18").copy(name = "Origin of Symmetry", type = "album"),
                    ),
            )
            spotify.has("Gorillaz", albums = listOf(album("dd", "2005-05-11").copy(name = "Demon Days", type = "album")))
            spotify.songs =
                listOf(
                    PlayedSong("Hysteria", listOf("Muse"), "Absolution", 6),
                    PlayedSong("Time Is Running Out", listOf("Muse"), "ABSOLUTION", 2),
                    // A single is nothing to hear the rest of.
                    PlayedSong("Time Is Running Out", listOf("Muse"), "Time Is Running Out", 9),
                    // Heard through: four of its songs.
                    PlayedSong("New Born", listOf("Muse"), "Origin of Symmetry", 3),
                    PlayedSong("Bliss", listOf("Muse"), "Origin of Symmetry", 3),
                    PlayedSong("Plug In Baby", listOf("Muse"), "Origin of Symmetry", 3),
                    PlayedSong("Citizen Erased", listOf("Muse"), "Origin of Symmetry", 3),
                    PlayedSong("Feel Good Inc.", listOf("Gorillaz", "De La Soul"), "Demon Days", 4),
                    // Played once: not yet a taste for the album.
                    PlayedSong("Kemet", listOf("Arsenik"), "Kemet", 1),
                )
            val row = spotify.rows.shelves().single { it.key == SpotifyHomeShelf.FINISH_ALBUMS }
            // The most played first.
            assertEquals(listOf("abs" to "Muse", "dd" to "Gorillaz"), row.entries.map { it.id to it.detail })

            // One album alone is not a row.
            spotify.songs = spotify.songs.filterNot { it.album == "Demon Days" }
            assertTrue(spotify.rows.shelves().none { it.key == SpotifyHomeShelf.FINISH_ALBUMS })
        }

    @Test
    fun anAlbumTheArtistsPageDoesNotListIsLookedForByItsName() =
        runTest {
            val spotify = Spotify()
            spotify.played = listOf(ListenedArtist("Muse", 9.0))
            // The page of an artist has the newest albums only.
            spotify.has("Muse", albums = listOf(album("wotp", "2022-08-26").copy(name = "Will of the People", type = "album")))
            spotify.albumsByName["Muse/Black Holes and Revelations"] = album("bhar", "2006-07-03").copy(name = "Black Holes and Revelations", type = "album")
            spotify.songs =
                listOf(
                    PlayedSong("Compliance", listOf("Muse"), "Will of the People", 3),
                    PlayedSong("Starlight", listOf("Muse"), "Black Holes and Revelations", 5),
                    PlayedSong("Hysteria", listOf("Muse"), "Absolution", 4),
                )
            val row = spotify.rows.shelves().single { it.key == SpotifyHomeShelf.FINISH_ALBUMS }
            assertEquals(listOf("bhar", "wotp"), row.entries.map { it.id })
            // Only what the page does not list is asked for, the most played first.
            assertEquals(listOf("Muse/Black Holes and Revelations", "Muse/Absolution"), spotify.albumsAsked)

            // What Spotify answered, an album or none, holds for the day.
            spotify.rows.shelves()
            assertEquals(2, spotify.albumsAsked.size)
            spotify.day = TODAY + 1
            spotify.rows.shelves()
            assertEquals(4, spotify.albumsAsked.size)
        }

    @Test
    fun aFewAlbumsAreLookedForAtATimeAndAFailureIsAskedAgain() =
        runTest {
            val spotify = Spotify()
            spotify.played = listOf(ListenedArtist("Muse", 9.0))
            spotify.has("Muse")
            spotify.songs = (1..6).map { PlayedSong("Song $it", listOf("Muse"), "Album $it", 10 - it) }
            spotify.failing = setOf("Album 1")
            spotify.rows.shelves()
            assertEquals((1..4).map { "Muse/Album $it" }, spotify.albumsAsked)

            // The next time: the one that failed again, and with it those that had to wait.
            spotify.albumsAsked.clear()
            spotify.failing = emptySet()
            spotify.rows.shelves()
            assertEquals(listOf("Muse/Album 1", "Muse/Album 5", "Muse/Album 6"), spotify.albumsAsked)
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
