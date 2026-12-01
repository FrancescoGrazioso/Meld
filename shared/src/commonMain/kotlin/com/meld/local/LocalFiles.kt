package com.meld.local

import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Upstream tells a song that is a file on the device by this start of its id, next to [SongItem.isLocal]. */
const val LOCAL_SONG_PREFIX = "local_"

/**
 * A song file of the device's music collection. [id] is the collection's own number for it, which is all the
 * player needs to open the file; [artwork] is an address the image loader of the platform can read.
 */
data class LocalTrack(
    val id: Long,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val artwork: String?,
    /** Epoch seconds, as the collection keeps it. */
    val addedAt: Long,
)

/** The song the app's lists and player take: marked local, so nothing is asked of YouTube for it. */
fun LocalTrack.toSong(): SongItem =
    SongItem(
        id = LOCAL_SONG_PREFIX + id,
        title = title,
        thumbnail = artwork,
        artists = listOfNotNull(artist?.takeIf(String::isNotBlank)?.let { ArtistTiny(id = null, name = it) }),
        album = album?.takeIf(String::isNotBlank)?.let { AlbumTiny(id = null, name = it) },
        duration = (durationMs / 1000).takeIf { it > 0 },
        isLocal = true,
    )

/** The collection's number of the file behind [songId], or null when the song is not a file Meld listed. */
fun localTrackId(songId: String): Long? = songId.removePrefix(LOCAL_SONG_PREFIX).takeIf { it.length < songId.length }?.toLongOrNull()

/** The device's music collection, where a platform has one Meld can read. */
fun interface LocalFiles {
    /** Every song file, newest first. Throws when access is not granted. */
    suspend fun tracks(): List<LocalTrack>
}

sealed interface LocalFilesState {
    /** Nothing read yet: access not granted, or not asked for. */
    data object Idle : LocalFilesState

    data object Loading : LocalFilesState

    data class Loaded(
        val songs: List<SongItem>,
    ) : LocalFilesState

    data object Failed : LocalFilesState
}

/**
 * What Meld knows of the device's song files. Nothing is stored: the collection is read again at each
 * [refresh], which takes a moment even for thousands of files, so a file added or removed shows at the next visit.
 */
class LocalFilesStore(
    private val files: LocalFiles?,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow<LocalFilesState>(LocalFilesState.Idle)
    private var reading: Job? = null

    /** False where the platform gives Meld no collection to read: nothing about local files is shown there. */
    val available: Boolean get() = files != null

    val state: StateFlow<LocalFilesState> = mutableState.asStateFlow()

    /** Reads the collection again. The list on screen stays until the new one is there. */
    fun refresh() {
        val files = files ?: return
        if (reading?.isActive == true) return
        if (mutableState.value !is LocalFilesState.Loaded) mutableState.value = LocalFilesState.Loading
        reading =
            scope.launch {
                mutableState.value =
                    try {
                        LocalFilesState.Loaded(files.tracks().map(LocalTrack::toSong))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        LocalFilesState.Failed
                    }
            }
    }

    /** Access was taken away, or never given: what was read is no longer shown. */
    fun forget() {
        reading?.cancel()
        mutableState.value = LocalFilesState.Idle
    }
}
