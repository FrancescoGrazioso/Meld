package com.meld.spotify.library

import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.SpotifyTrackItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class SpotifyTrackArrangementTest {
    private fun item(
        id: String,
        name: String,
        artist: String,
        album: String,
        seconds: Int,
        added: String?,
    ) = SpotifyTrackItem(
        uid = id,
        uri = "spotify:track:$id",
        addedAt = added,
        track =
            SpotifyTrack(
                id = id,
                uri = "spotify:track:$id",
                name = name,
                artists = listOf(SpotifyArtist(id = artist, uri = "spotify:artist:$artist", name = artist)),
                album = SpotifyAlbum(id = album, uri = "spotify:album:$album", name = album),
                durationMs = seconds * 1000L,
                explicit = false,
            ),
    )

    private val list =
        listOf(
            item("a", "Numb", "Linkin Park", "Meteora", 187, "2026-01-03T10:00:00Z"),
            item("b", "Faint", "Linkin Park", "Meteora", 162, "2026-03-01T10:00:00Z"),
            item("c", "Feel Good Inc.", "Gorillaz", "Demon Days", 222, null),
            SpotifyTrackItem(uid = "d", uri = "spotify:episode:x", addedAt = "2026-02-01T10:00:00Z", track = null),
        )

    private fun ids(items: List<SpotifyTrackItem>) = items.map { it.uid }

    @Test
    fun thePlainViewIsTheListItself() {
        assertSame(list, list.arranged("", SpotifyTrackOrder(SpotifyTrackSort.SPOTIFY)))
        assertSame(list, list.arranged("   ", SpotifyTrackOrder(SpotifyTrackSort.SPOTIFY)))
    }

    @Test
    fun searchLooksAtTitleArtistAndAlbumAndWantsEveryWord() {
        assertEquals(listOf("a", "b"), ids(list.arranged("linkin", SpotifyTrackOrder(SpotifyTrackSort.SPOTIFY))))
        assertEquals(listOf("c"), ids(list.arranged("demon good", SpotifyTrackOrder(SpotifyTrackSort.SPOTIFY))))
        assertEquals(listOf("b"), ids(list.arranged("METEORA faint", SpotifyTrackOrder(SpotifyTrackSort.SPOTIFY))))
        assertEquals(emptyList(), ids(list.arranged("linkin demon", SpotifyTrackOrder(SpotifyTrackSort.SPOTIFY))))
    }

    @Test
    fun eachOrderSortsTheTracksAndLeavesOutWhatHasNone() {
        assertEquals(listOf("b", "c", "a"), ids(list.arranged("", SpotifyTrackOrder(SpotifyTrackSort.TITLE))))
        assertEquals(listOf("c", "a", "b"), ids(list.arranged("", SpotifyTrackOrder(SpotifyTrackSort.ARTIST))))
        assertEquals(listOf("c", "a", "b"), ids(list.arranged("", SpotifyTrackOrder(SpotifyTrackSort.ALBUM))))
        assertEquals(listOf("b", "a", "c"), ids(list.arranged("", SpotifyTrackOrder(SpotifyTrackSort.DURATION))))
        // Newest first; the one Spotify gives no date for comes last.
        assertEquals(listOf("b", "a", "c"), ids(list.arranged("", SpotifyTrackOrder(SpotifyTrackSort.DATE_ADDED))))
    }

    @Test
    fun eachOrderCanGoTheOtherWay() {
        fun SpotifyTrackSort.turned() = ids(list.arranged("", SpotifyTrackOrder(this, descending = !startsDescending)))
        assertEquals(listOf("a", "c", "b"), SpotifyTrackSort.TITLE.turned())
        // Tracks that are equal stay as Spotify has them, whichever way the list goes.
        assertEquals(listOf("a", "b", "c"), SpotifyTrackSort.ARTIST.turned())
        assertEquals(listOf("a", "b", "c"), SpotifyTrackSort.ALBUM.turned())
        assertEquals(listOf("c", "a", "b"), SpotifyTrackSort.DURATION.turned())
        // Oldest first, and the one without a date is still last.
        assertEquals(listOf("a", "b", "c"), SpotifyTrackSort.DATE_ADDED.turned())
        // Added together, all with one date: the other way still shows the list from its other end.
        val together = list.take(3).map { it.copy(addedAt = "2026-01-03T10:00:00Z") }
        assertEquals(listOf("a", "b", "c"), ids(together.arranged("", SpotifyTrackOrder(SpotifyTrackSort.DATE_ADDED))))
        assertEquals(listOf("c", "b", "a"), ids(together.arranged("", SpotifyTrackOrder(SpotifyTrackSort.DATE_ADDED, descending = false))))
        // Spotify's own order from its end: no plain view any more, so nothing can be moved in it.
        assertEquals(listOf("c", "b", "a"), SpotifyTrackSort.SPOTIFY.turned())
        assertEquals(false, isSpotifyArrangement("", SpotifyTrackOrder(SpotifyTrackSort.SPOTIFY, descending = true)))
        assertEquals(listOf("b", "a"), ids(list.arranged("linkin", SpotifyTrackOrder(SpotifyTrackSort.SPOTIFY, descending = true))))
    }

    @Test
    fun theOrderOfEachListIsRememberedAndSpotifysOwnIsNotKept() {
        var stored = ""
        assertEquals(SpotifyTrackOrder(), spotifyOrderOf(stored, "PLAYLIST:a"))
        stored = withSpotifyOrder(stored, "PLAYLIST:a", SpotifyTrackOrder(SpotifyTrackSort.TITLE))
        stored = withSpotifyOrder(stored, "ALBUM:b", SpotifyTrackOrder(SpotifyTrackSort.DURATION))
        stored = withSpotifyOrder(stored, "PLAYLIST:a", SpotifyTrackOrder(SpotifyTrackSort.ARTIST))
        assertEquals(SpotifyTrackOrder(SpotifyTrackSort.ARTIST), spotifyOrderOf(stored, "PLAYLIST:a"))
        assertEquals(SpotifyTrackOrder(SpotifyTrackSort.DURATION), spotifyOrderOf(stored, "ALBUM:b"))
        stored = withSpotifyOrder(stored, "PLAYLIST:a", SpotifyTrackOrder())
        assertEquals("ALBUM:b=DURATION", stored)
        // Only the newest lists are kept.
        assertEquals("c=TITLE", withSpotifyOrder(stored, "c", SpotifyTrackOrder(SpotifyTrackSort.TITLE), limit = 1))
    }

    @Test
    fun theWayAnOrderGoesIsRememberedAndWhatWasKeptBeforeThereWasOneStillCounts() {
        SpotifyTrackSort.entries.forEach { sort ->
            listOf(true, false).forEach { descending ->
                val order = SpotifyTrackOrder(sort, descending)
                assertEquals(order, spotifyOrderOf(withSpotifyOrder("", "PLAYLIST:a", order), "PLAYLIST:a"))
            }
        }
        assertEquals(SpotifyTrackOrder(SpotifyTrackSort.DATE_ADDED, descending = true), spotifyOrderOf("PLAYLIST:a=DATE_ADDED", "PLAYLIST:a"))
        assertEquals(SpotifyTrackOrder(SpotifyTrackSort.TITLE, descending = false), spotifyOrderOf("PLAYLIST:a=TITLE", "PLAYLIST:a"))
        assertEquals("PLAYLIST:a=TITLE:DESC", withSpotifyOrder("", "PLAYLIST:a", SpotifyTrackOrder(SpotifyTrackSort.TITLE, descending = true)))
        assertEquals(SpotifyTrackOrder(), spotifyOrderOf("PLAYLIST:a=NONSENSE:DESC", "PLAYLIST:a"))
    }
}
