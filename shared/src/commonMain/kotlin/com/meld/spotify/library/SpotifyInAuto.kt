package com.meld.spotify.library

import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyLibraryItem
import com.meld.spotify.SpotifyPlaylist
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.playback.SpotifyResolution
import com.meld.spotify.playback.SpotifyTrackResolver
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.mp.KoinPlatform
import kotlin.concurrent.Volatile

/** A Spotify list as the car shows it: a folder to open. */
data class SpotifyAutoFolder(
    val mediaId: String,
    val title: String,
    val imageUrl: String?,
)

/**
 * The Spotify library for the car's media browser, where everything is a tree of folders and playable
 * songs: one "Spotify" folder with the Liked Songs and every playlist of the library, and under each of
 * them its tracks as the YouTube songs that play for them. The songs are plain songs of the app from
 * there on, so the car plays, queues and skips them like any other.
 *
 * A list shows its first [MAX_TRACKS] tracks, and opens with those already matched to YouTube: that costs
 * no search. The tracks never matched are looked up while the list is on screen, a few at a time, and the
 * car is told through [onChanged] to read the list again. Only a list with nothing matched yet waits, for
 * its first few tracks, so that it does not open empty.
 */
class SpotifyInAuto(
    private val store: SpotifyLibraryStore,
    private val resolver: SpotifyTrackResolver,
    private val connection: SpotifyConnection,
    private val scope: CoroutineScope,
) {
    // Spotify track id to the song that plays for it, null where YouTube has none. Kept for the session, so
    // a list opened again costs nothing; a lookup that failed is not kept and is tried again.
    private val known = HashMap<String, SongItem?>()
    private val lock = Mutex()
    private val completing = HashSet<String>()

    /** Called with the id of a list whose songs have grown; the service passes it on to the car. */
    @Volatile
    var onChanged: (mediaId: String, count: Int) -> Unit = { _, _ -> }

    /** Whether there is a Spotify folder to show at all. */
    val available: Boolean get() = connection.state.value is SpotifyConnectionState.Connected

    /** The Liked Songs, then the playlists in the library's order, those inside folders included. Empty when they cannot be read. */
    suspend fun folders(likedSongsTitle: String): List<SpotifyAutoFolder> =
        try {
            listOf(SpotifyAutoFolder(LIKED, likedSongsTitle, null)) +
                playlists(null).distinctBy { it.id }.map { SpotifyAutoFolder(PLAYLIST + it.id, it.name, it.images.url(IMAGE_SIZE)) }
        } catch (error: SpotifyError) {
            emptyList()
        }

    /**
     * The songs of the list [mediaId] as far as they are known, or null when it is not one of Spotify's.
     * Tracks without a YouTube song are left out; a list that cannot be read is empty.
     */
    suspend fun songs(mediaId: String): List<SongItem>? {
        val collection =
            when {
                mediaId == LIKED -> store.collection(SpotifyCollectionType.LIKED, "")
                mediaId.startsWith(PLAYLIST) -> store.collection(SpotifyCollectionType.PLAYLIST, mediaId.removePrefix(PLAYLIST))
                else -> return null
            }
        val tracks =
            try {
                firstTracks(collection)
            } catch (error: SpotifyError) {
                return emptyList()
            }
        val unknown = lock.withLock { tracks.filter { it.id !in known } }
        if (unknown.isNotEmpty()) {
            remember(resolver.stored(unknown))
            val missing = lock.withLock { unknown.filter { it.id !in known } }
            // Nothing to show yet: the first few are worth waiting for.
            val first = if (songsOf(tracks).isEmpty()) missing.take(FIRST_LOOKUPS) else emptyList()
            if (first.isNotEmpty()) remember(first.map { it.id }.zip(resolver.resolveAll(first)).toMap())
            complete(mediaId, tracks, missing.drop(first.size))
        }
        return songsOf(tracks)
    }

    /** As many pages as it takes for [MAX_TRACKS] playable tracks, not the whole list. */
    private suspend fun firstTracks(collection: SpotifyCollection): List<SpotifyTrack> {
        while (true) {
            val state = collection.tracks.state.value
            val playable = state.items.mapNotNull { it.playableTrack }
            if (playable.size >= MAX_TRACKS || state.complete) return playable.take(MAX_TRACKS)
            if (!collection.tracks.next()) return collection.tracks.state.value.items.mapNotNull { it.playableTrack }.take(MAX_TRACKS)
        }
    }

    /** Looks the rest up while the list is on screen; one such run per list. */
    private suspend fun complete(
        mediaId: String,
        tracks: List<SpotifyTrack>,
        missing: List<SpotifyTrack>,
    ) {
        if (missing.isEmpty() || !lock.withLock { completing.add(mediaId) }) return
        scope.launch {
            try {
                for (batch in missing.chunked(LOOKUP_BATCH)) {
                    remember(batch.map { it.id }.zip(resolver.resolveAll(batch)).toMap())
                    onChanged(mediaId, songsOf(tracks).size)
                }
            } finally {
                lock.withLock { completing.remove(mediaId) }
            }
        }
    }

    private suspend fun remember(resolved: Map<String, SpotifyResolution>) =
        lock.withLock {
            resolved.forEach { (id, resolution) ->
                when (resolution) {
                    is SpotifyResolution.Matched -> known[id] = resolution.song
                    SpotifyResolution.NoMatch -> known[id] = null
                    is SpotifyResolution.Failed -> Unit
                }
            }
        }

    private suspend fun songsOf(tracks: List<SpotifyTrack>): List<SongItem> = lock.withLock { tracks.mapNotNull { known[it.id] }.distinctBy { it.id } }

    private suspend fun playlists(folderUri: String?): List<SpotifyPlaylist> =
        store.playlists(folderUri).loadAll().flatMap {
            when (it) {
                is SpotifyLibraryItem.Playlist -> listOf(it.playlist)
                is SpotifyLibraryItem.Folder -> playlists(it.folder.uri)
            }
        }

    companion object {
        /** The folder at the root of the car's browser. */
        const val ROOT = "auto:spotify"
        private const val LIKED = "auto:spotify:liked"
        private const val PLAYLIST = "auto:spotify:playlist:"
        const val MAX_TRACKS = 100
        internal const val FIRST_LOOKUPS = 8
        private const val LOOKUP_BATCH = 8
        private const val IMAGE_SIZE = 300

        /** Whether [mediaId] is a folder under [ROOT]. */
        fun isList(mediaId: String): Boolean = mediaId == LIKED || mediaId.startsWith(PLAYLIST)

        /** Null when Meld's Spotify side is not set up in this process. */
        fun instance(): SpotifyInAuto? = KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyInAuto>()
    }
}
