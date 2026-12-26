package com.meld.local

import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Upstream tells a song that is a file on the device by this start of its id, next to [SongItem.isLocal]. */
const val LOCAL_SONG_PREFIX = "local_"

/**
 * How Meld before the KMP rewrite named the same songs, with the same number after it. The songs it kept
 * in the library, in the likes and in playlists came over with these ids, and still point at their files.
 */
private const val LEGACY_LOCAL_SONG_PREFIX = "local:"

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
fun localTrackId(songId: String): Long? =
    listOf(LOCAL_SONG_PREFIX, LEGACY_LOCAL_SONG_PREFIX)
        .firstOrNull(songId::startsWith)
        ?.let { songId.substring(it.length).toLongOrNull() }

/** How the list of files is ordered. */
enum class LocalFilesSort {
    /** As the collection gives them: the newest file first. */
    ADDED,
    TITLE,
    ARTIST,
}

/** [songs], which come newest first, in [sort]'s order. Songs without an artist go last, in their own order. */
fun List<SongItem>.sortedForLocalFiles(sort: LocalFilesSort): List<SongItem> =
    when (sort) {
        LocalFilesSort.ADDED -> this
        LocalFilesSort.TITLE -> sortedBy { it.title.lowercase() }
        LocalFilesSort.ARTIST ->
            sortedWith(
                compareBy<SongItem> { it.artists.isEmpty() }
                    .thenBy { it.artists.firstOrNull()?.name?.lowercase().orEmpty() }
                    .thenBy { it.album?.name?.lowercase().orEmpty() }
                    .thenBy { it.title.lowercase() },
            )
    }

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
    covers: LocalCovers?,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow<LocalFilesState>(LocalFilesState.Idle)
    private var reading: Job? = null

    /** False where the platform gives Meld no collection to read: nothing about local files is shown there. */
    val available: Boolean get() = files != null

    /** What was read, each song with the cover the user chose for it. */
    val state: StateFlow<LocalFilesState> =
        if (covers == null) {
            mutableState.asStateFlow()
        } else {
            combine(mutableState, covers.covers) { read, chosen ->
                if (read is LocalFilesState.Loaded && chosen.isNotEmpty()) {
                    LocalFilesState.Loaded(read.songs.map { song -> chosen[song.id]?.let { song.copy(thumbnail = it) } ?: song })
                } else {
                    read
                }
            }.stateIn(scope, SharingStarted.Eagerly, LocalFilesState.Idle)
        }

    /**
     * Reads the collection again. The list on screen stays until the new one is there. A read still under way
     * is dropped for the new one: what is asked for last follows what was last changed, a permission given or an
     * option switched, and a read that began before it would show the list as it was.
     */
    fun refresh() {
        val files = files ?: return
        reading?.cancel()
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

/** How the files are looked at: one by one, or gathered by what their tags say. */
enum class LocalFilesView {
    SONGS,
    ALBUMS,
    ARTISTS,
}

/**
 * The songs of one album or of one artist, as the files' own tags name them. [key] tells groups of the same
 * name apart; [detail] is the artist of an album; [thumbnail] is the cover of the first song that has one.
 */
data class LocalFilesGroup(
    val key: String,
    val name: String,
    val detail: String?,
    val thumbnail: String?,
    val songs: List<SongItem>,
)

/**
 * [songs] gathered for [view], by name. A file whose tags do not name an album, or an artist, is in no group:
 * it is still in the list of songs, and a group called "unknown" would only gather what has nothing in common.
 * Two albums of one name by different artists are two groups; the same name written with other capitals is one.
 * An artist's group holds every file that credits the artist, alone or with others.
 */
fun List<SongItem>.groupedForLocalFiles(view: LocalFilesView): List<LocalFilesGroup> {
    fun group(
        key: String,
        name: String,
        detail: String?,
        songs: List<SongItem>,
    ) = LocalFilesGroup(key, name, detail, songs.firstNotNullOfOrNull { it.thumbnail }, songs)
    return when (view) {
        LocalFilesView.SONGS -> {
            emptyList()
        }

        LocalFilesView.ALBUMS -> {
            filter { !it.album?.name.isNullOrBlank() }
                .groupBy { song -> song.album!!.name.trim().lowercase() to song.artists.firstOrNull()?.name?.trim()?.lowercase() }
                .map { (key, songs) -> group("album:${key.first}:${key.second}", songs.first().album!!.name.trim(), songs.first().artists.firstOrNull()?.name, songs) }
        }

        LocalFilesView.ARTISTS -> {
            flatMap { song -> song.artists.map { it.name.trim() }.filter(String::isNotBlank).distinctBy { it.lowercase() }.map { it to song } }
                .groupBy({ it.first.lowercase() }, { it })
                .map { (key, credits) -> group("artist:$key", credits.first().first, null, credits.map { it.second }) }
        }
    }.sortedBy { it.name.lowercase() }
}
