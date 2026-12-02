package com.meld.local

import com.meld.db.LocalSongCoverEntity
import com.meld.db.LocalSongDao
import com.meld.db.SpotifyPlaylistLocalSongEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LocalSongStoresTest {
    private class Dao : LocalSongDao {
        val songs = MutableStateFlow<List<SpotifyPlaylistLocalSongEntity>>(emptyList())
        val chosen = MutableStateFlow<List<LocalSongCoverEntity>>(emptyList())

        override fun songsOf(playlistId: String): Flow<List<SpotifyPlaylistLocalSongEntity>> =
            songs.map { list -> list.filter { it.playlistId == playlistId }.sortedBy { it.addedAt } }

        override suspend fun playlistsWith(songId: String) = songs.value.filter { it.songId == songId }.map { it.playlistId }

        override suspend fun add(song: SpotifyPlaylistLocalSongEntity) =
            songs.update { list -> list.filterNot { it.playlistId == song.playlistId && it.songId == song.songId } + song }

        override suspend fun remove(
            playlistId: String,
            songId: String,
        ) = songs.update { list -> list.filterNot { it.playlistId == playlistId && it.songId == songId } }

        override fun covers(): Flow<List<LocalSongCoverEntity>> = chosen

        override suspend fun cover(songId: String) = chosen.value.firstOrNull { it.songId == songId }

        override suspend fun setCover(cover: LocalSongCoverEntity) = chosen.update { list -> list.filterNot { it.songId == cover.songId } + cover }

        override suspend fun clearCover(songId: String) = chosen.update { list -> list.filterNot { it.songId == songId } }
    }

    private class Files : LocalCoverFiles {
        val kept = ArrayList<String>()
        val dropped = ArrayList<String>()

        override suspend fun keep(
            songId: String,
            source: String,
        ): String = "file:///covers/$songId-${kept.size}".also { kept += it }

        override suspend fun drop(address: String) {
            dropped += address
        }
    }

    private fun song(id: Long) = LocalTrack(id, "Title $id", "Artist", "Album", 200_000, "content://art/$id", addedAt = id).toSong()

    @Test
    fun aFileInASpotifyPlaylistIsKeptWithWhatItsRowShows() =
        runTest(UnconfinedTestDispatcher()) {
            val dao = Dao()
            var clock = 10L
            val store = SpotifyPlaylistLocalSongs(dao, LocalCovers(dao, null, backgroundScope), now = { clock++ })

            store.add("pl1", song(2))
            store.add("pl1", song(1))
            store.add("pl2", song(1))
            // Adding it again changes nothing but the moment.
            store.add("pl1", song(2))

            val inFirst = store.songs("pl1").first()
            assertEquals(listOf("local_1", "local_2"), inFirst.map { it.id })
            assertTrue(inFirst.all { it.isLocal })
            assertEquals("Title 1", inFirst.first().title)
            assertEquals(listOf("Artist"), inFirst.first().artists.map { it.name })
            assertEquals("Album", inFirst.first().album?.name)
            assertEquals(200L, inFirst.first().duration)
            assertEquals(setOf("pl1", "pl2"), store.playlistsWith("local_1"))

            store.remove("pl1", "local_1")
            assertEquals(listOf("local_2"), store.songs("pl1").first().map { it.id })
            assertEquals(setOf("pl2"), store.playlistsWith("local_1"))
        }

    @Test
    fun aChosenCoverReplacesTheFilesOwnWhereverMeldListsTheSong() =
        runTest(UnconfinedTestDispatcher()) {
            val dao = Dao()
            val files = Files()
            val covers = LocalCovers(dao, files, backgroundScope)
            val playlists = SpotifyPlaylistLocalSongs(dao, covers)
            val list = LocalFilesStore(files = { listOf(LocalTrack(1, "Title 1", null, null, 200_000, "content://art/1", 1)) }, covers, backgroundScope)
            list.refresh()
            playlists.add("pl1", song(1))
            assertTrue(covers.available)

            covers.set("local_1", "content://picked/a")
            assertEquals("file:///covers/local_1-0", covers.apply(song(1)).thumbnail)
            assertEquals("file:///covers/local_1-0", (list.state.value as LocalFilesState.Loaded).songs.single().thumbnail)
            assertEquals("file:///covers/local_1-0", playlists.songs("pl1").first().single().thumbnail)

            // A second choice takes the place of the first, whose picture is not kept around.
            covers.set("local_1", "content://picked/b")
            assertEquals("file:///covers/local_1-1", covers.apply(song(1)).thumbnail)
            assertEquals(listOf("file:///covers/local_1-0"), files.dropped)

            covers.clear("local_1")
            assertEquals("content://art/1", covers.apply(song(1)).thumbnail)
            assertEquals("content://art/1", (list.state.value as LocalFilesState.Loaded).songs.single().thumbnail)
            assertEquals(listOf("file:///covers/local_1-0", "file:///covers/local_1-1"), files.dropped)
        }

    @Test
    fun aPlatformWithNowhereToKeepPicturesChoosesNoCover() =
        runTest(UnconfinedTestDispatcher()) {
            val dao = Dao()
            val covers = LocalCovers(dao, null, backgroundScope)
            assertFalse(covers.available)
            covers.set("local_1", "content://picked/a")
            assertEquals(emptyMap(), covers.covers.value)
        }

    @Test
    fun aSongIsAFileByUpstreamsMarks() {
        assertTrue(song(1).isLocalFile())
        assertTrue(song(1).copy(isLocal = false).isLocalFile())
        assertFalse(song(1).copy(id = "dQw4w9WgXcQ", isLocal = false).isLocalFile())
    }
}
