package com.meld.local

import com.meld.db.LocalSongCoverEntity
import com.meld.db.LocalSongDao
import com.meld.db.SpotifyPlaylistLocalSongEntity
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlin.time.Clock

/**
 * Where a platform keeps the pictures the user picks as covers. [keep] copies what the picker handed over
 * ([source], an address only the platform can read, and often only for a moment) to a place that lasts and
 * returns the address the image loader reads it from; [drop] removes it.
 */
interface LocalCoverFiles {
    suspend fun keep(
        songId: String,
        source: String,
    ): String

    suspend fun drop(address: String)
}

/**
 * The covers the user chose for song files. A file carries one cover for a whole album at best, and often
 * none; this one is Meld's and stays with the song wherever Meld lists it itself. A song the app's own
 * library stored before the change keeps the picture it was stored with.
 */
class LocalCovers(
    private val dao: LocalSongDao,
    private val files: LocalCoverFiles?,
    scope: CoroutineScope,
) {
    /** False where the platform has nowhere to keep a picked picture. */
    val available: Boolean get() = files != null

    /** Song id to the address of its cover. */
    val covers: StateFlow<Map<String, String>> =
        dao
            .covers()
            .map { list -> list.associate { it.songId to it.artwork } }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** [song] with the cover chosen for it, if any. */
    fun apply(song: SongItem): SongItem = covers.value[song.id]?.let { song.copy(thumbnail = it) } ?: song

    suspend fun set(
        songId: String,
        source: String,
    ) {
        val files = files ?: return
        val previous = dao.cover(songId)
        val address = files.keep(songId, source)
        dao.setCover(LocalSongCoverEntity(songId, address, Clock.System.now().toEpochMilliseconds()))
        if (previous != null && previous.artwork != address) files.drop(previous.artwork)
    }

    suspend fun clear(songId: String) {
        val previous = dao.cover(songId) ?: return
        dao.clearCover(songId)
        files?.drop(previous.artwork)
    }
}

/**
 * The song files the user put in Spotify playlists. They are Meld's alone: nothing here is ever sent to
 * Spotify, which has no way to hold a file, and the playlist on Spotify stays as it is.
 */
class SpotifyPlaylistLocalSongs(
    private val dao: LocalSongDao,
    private val covers: LocalCovers,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    /** The files in [playlistId], in the order they were added, each with its chosen cover. */
    fun songs(playlistId: String): Flow<List<SongItem>> =
        combine(dao.songsOf(playlistId), covers.covers) { songs, chosen ->
            songs.map { entity -> entity.toSong().let { song -> chosen[song.id]?.let { song.copy(thumbnail = it) } ?: song } }
        }

    suspend fun playlistsWith(songId: String): Set<String> = dao.playlistsWith(songId).toSet()

    suspend fun add(
        playlistId: String,
        song: SongItem,
    ) = dao.add(
        SpotifyPlaylistLocalSongEntity(
            playlistId = playlistId,
            songId = song.id,
            title = song.title,
            artist = song.artists.firstOrNull()?.name,
            album = song.album?.name,
            durationSeconds = song.duration,
            artwork = song.thumbnail,
            addedAt = now(),
        ),
    )

    suspend fun remove(
        playlistId: String,
        songId: String,
    ) = dao.remove(playlistId, songId)
}

private fun SpotifyPlaylistLocalSongEntity.toSong(): SongItem =
    SongItem(
        id = songId,
        title = title,
        thumbnail = artwork,
        artists = listOfNotNull(artist?.let { ArtistTiny(id = null, name = it) }),
        album = album?.let { AlbumTiny(id = null, name = it) },
        duration = durationSeconds,
        isLocal = true,
    )

/** Whether [song] is a file of the device, by the marks upstream goes by. */
fun SongItem.isLocalFile(): Boolean = isLocal || localTrackId(id) != null
