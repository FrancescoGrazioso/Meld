package com.meld.spotify.library

import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.ui.screens.LibrarySortType
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Where the Spotify rows go in the library under each of its sorts. Reported on Discord on 20 December 2026:
 * with any sort but the name, the Spotify playlists stayed where they were whatever the direction.
 */
class LibrarySortTest {
    private fun row(
        name: String,
        addedAt: Long? = null,
        playedAt: Long? = null,
        count: Int? = null,
        kind: SpotifyLibraryEntryKind = SpotifyLibraryEntryKind.PLAYLIST,
    ) = SpotifyLibraryEntry(kind, name, name, count = count, addedAt = addedAt, playedAt = playedAt)

    private fun own(
        title: String,
        addedAt: Long? = null,
        songs: String? = null,
    ) = PlaylistItem(title, title, null, songCount = songs, libraryAddedAt = addedAt)

    private val liked = SpotifyLibraryEntry(SpotifyLibraryEntryKind.LIKED, "", "Liked Songs")

    /** The names of the cells, the app's own items as the library gave them. */
    private fun names(
        items: List<YTItem>,
        entries: List<SpotifyLibraryEntry>,
        sort: LibrarySortType,
        descending: Boolean,
        playbackValues: Map<String, Long> = emptyMap(),
    ): List<String> {
        val cells = libraryCells(items, entries, sort, descending, playbackValues)
        return List(cells.size) { cells.entry(it)?.name ?: items[cells.index(it)].title }
    }

    // In Spotify's order, which is none of the orders below.
    private val rows = listOf(liked, row("second", addedAt = 20, playedAt = 300), row("newest", addedAt = 30, playedAt = 100), row("oldest", addedAt = 10, playedAt = 200))

    @Test
    fun byDateAddedTheRowsGoBothWays() {
        assertEquals(listOf("Liked Songs", "newest", "second", "oldest"), names(emptyList(), rows, LibrarySortType.RECENTLY_ADDED, descending = true))
        assertEquals(listOf("Liked Songs", "oldest", "second", "newest"), names(emptyList(), rows, LibrarySortType.RECENTLY_ADDED, descending = false))
    }

    @Test
    fun byDateAddedTheRowsAreAmongTheAppsOwnItems() {
        val newestFirst = listOf(own("own 25", addedAt = 25), own("own 15", addedAt = 15), own("own 5", addedAt = 5))
        assertEquals(
            listOf("Liked Songs", "newest", "own 25", "second", "own 15", "oldest", "own 5"),
            names(newestFirst, rows, LibrarySortType.RECENTLY_ADDED, descending = true),
        )
        assertEquals(
            listOf("Liked Songs", "own 5", "oldest", "own 15", "second", "own 25", "newest"),
            names(newestFirst.reversed(), rows, LibrarySortType.RECENTLY_ADDED, descending = false),
        )
    }

    /** The library lists its items without a date last, both ways: a Spotify row without one goes with them. */
    @Test
    fun whatHasNoDateComesLastBothWays() {
        val undated = rows + row("folder", kind = SpotifyLibraryEntryKind.FOLDER)
        val items = listOf(own("own 15", addedAt = 15), own("own undated"))
        assertEquals(
            listOf("Liked Songs", "newest", "second", "own 15", "oldest", "folder", "own undated"),
            names(items, undated, LibrarySortType.RECENTLY_ADDED, descending = true),
        )
        assertEquals(
            listOf("Liked Songs", "oldest", "own 15", "second", "newest", "folder", "own undated"),
            names(items, undated, LibrarySortType.RECENTLY_ADDED, descending = false),
        )
    }

    @Test
    fun byWhatWasPlayedLastTheRowsMeetTheLibrarysOwnPlays() {
        val items = listOf(own("VLmine"))
        val plays = mapOf("mine" to 250L)
        assertEquals(
            listOf("Liked Songs", "second", "VLmine", "oldest", "newest"),
            names(items, rows, LibrarySortType.RECENTLY_PLAYED, descending = true, plays),
        )
        assertEquals(
            listOf("Liked Songs", "newest", "oldest", "VLmine", "second"),
            names(items, rows, LibrarySortType.RECENTLY_PLAYED, descending = false, plays),
        )
    }

    @Test
    fun byHowManySongsAPlaylistCountsAndAFolderDoesNot() {
        val counted = listOf(row("thirty", count = 30), row("folder", count = 99, kind = SpotifyLibraryEntryKind.FOLDER), row("three", count = 3))
        val items = listOf(own("own ten", songs = "10"))
        assertEquals(listOf("three", "own ten", "thirty", "folder"), names(items, counted, LibrarySortType.SONG_COUNT, descending = false))
        assertEquals(listOf("thirty", "own ten", "three", "folder"), names(items, counted, LibrarySortType.SONG_COUNT, descending = true))
    }

    /** Spotify does not say when a playlist was changed: its own order, by what was last used, stands in for it. */
    @Test
    fun byLastUpdateTheRowsKeepSpotifysOrderWhichTheDirectionTurnsRound() {
        val items = listOf(own("own"))
        assertEquals(listOf("Liked Songs", "second", "newest", "oldest", "own"), names(items, rows, LibrarySortType.LAST_UPDATED, descending = true))
        assertEquals(listOf("Liked Songs", "oldest", "newest", "second", "own"), names(items, rows, LibrarySortType.LAST_UPDATED, descending = false))
    }

    /** Nothing of Spotify's to compare: the rows come first as Spotify has them, both ways. */
    @Test
    fun byListeningTimeTheRowsStayAsSpotifyHasThem() {
        val items = listOf(own("own"))
        listOf(true, false).forEach { descending ->
            assertEquals(listOf("Liked Songs", "second", "newest", "oldest", "own"), names(items, rows, LibrarySortType.PLAYTIME, descending))
            assertEquals(listOf("Liked Songs", "second", "newest", "oldest", "own"), names(items, rows, LibrarySortType.MANUAL, descending))
        }
    }

    @Test
    fun whatWasPlayedInMeldIsKeptAndTheLatestWins() {
        var kept = ""
        var time = 100L
        val plays = SpotifyLastPlays({ kept }, { kept = it }, { time })
        plays.played("PLAYLIST:a")
        time = 200
        plays.played("ALBUM:b")
        time = 300
        plays.played("PLAYLIST:a")
        assertEquals(mapOf("PLAYLIST:a" to 300L, "ALBUM:b" to 200L), plays.plays.value)
        // The next run of the app reads what this one kept.
        assertEquals(plays.plays.value, SpotifyLastPlays({ kept }, {}, { 0 }).plays.value)
    }
}
