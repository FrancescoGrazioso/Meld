package com.meld.local

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LocalFilesTest {
    private fun track(
        id: Long,
        artist: String? = "Artist",
        album: String? = "Album",
        durationMs: Long = 185_400,
    ) = LocalTrack(id, "Title $id", artist, album, durationMs, "content://art/$id", addedAt = id)

    @Test
    fun aFileBecomesASongThePlayerTakesForLocal() {
        val song = track(42).toSong()
        assertEquals("local_42", song.id)
        assertTrue(song.isLocal)
        assertEquals("Title 42", song.title)
        assertEquals(listOf("Artist"), song.artists.map { it.name })
        assertEquals("Album", song.album?.name)
        assertEquals(185L, song.duration)
        assertEquals("content://art/42", song.thumbnail)

        // What the collection does not know is left out, not shown as a blank name.
        val bare = track(7, artist = " ", album = null, durationMs = 0).toSong()
        assertTrue(bare.artists.isEmpty())
        assertNull(bare.album)
        assertNull(bare.duration)
    }

    @Test
    fun onlyTheSongsMeldListedAreTakenForFiles() {
        assertEquals(42L, localTrackId("local_42"))
        assertNull(localTrackId("dQw4w9WgXcQ"))
        assertNull(localTrackId("42"))
        // An id of another making that starts the same way is not a file of the collection.
        assertNull(localTrackId("local_abc"))
        assertNull(localTrackId("local_"))
        // The songs the old Meld kept came over under its own name for the same file.
        assertEquals(42L, localTrackId("local:42"))
        assertNull(localTrackId("local:abc"))
    }

    @Test
    fun theListIsOrderedByWhatTheUserChose() {
        val songs =
            listOf(
                track(3, artist = "beta", album = "B").copy(title = "zeta"),
                track(2, artist = null).copy(title = "Alpha"),
                track(1, artist = "Alpha", album = "A").copy(title = "mid"),
            ).map(LocalTrack::toSong)
        assertEquals(listOf("local_3", "local_2", "local_1"), songs.sortedForLocalFiles(LocalFilesSort.ADDED).map { it.id })
        assertEquals(listOf("local_2", "local_1", "local_3"), songs.sortedForLocalFiles(LocalFilesSort.TITLE).map { it.id })
        // By artist whatever the case, and the songs without one after all the others.
        assertEquals(listOf("local_1", "local_3", "local_2"), songs.sortedForLocalFiles(LocalFilesSort.ARTIST).map { it.id })
    }

    @Test
    fun theStoreReadsTheCollectionAgainAtEachRefresh() =
        runTest(UnconfinedTestDispatcher()) {
            var files = listOf(track(1))
            var fail = false
            val store =
                LocalFilesStore(
                    files = { if (fail) throw SecurityException("no access") else files },
                    covers = null,
                    scope = backgroundScope,
                )
            assertTrue(store.available)
            assertEquals(LocalFilesState.Idle, store.state.value)

            store.refresh()
            assertEquals(listOf("local_1"), assertIs<LocalFilesState.Loaded>(store.state.value).songs.map { it.id })

            files = listOf(track(2), track(1))
            store.refresh()
            assertEquals(listOf("local_2", "local_1"), assertIs<LocalFilesState.Loaded>(store.state.value).songs.map { it.id })

            fail = true
            store.refresh()
            assertEquals(LocalFilesState.Failed, store.state.value)

            store.forget()
            assertEquals(LocalFilesState.Idle, store.state.value)
        }

    @Test
    fun aPlatformWithoutACollectionShowsNothing() =
        runTest(UnconfinedTestDispatcher()) {
            val store = LocalFilesStore(files = null, covers = null, scope = backgroundScope)
            assertFalse(store.available)
            store.refresh()
            assertEquals(LocalFilesState.Idle, store.state.value)
        }
}
