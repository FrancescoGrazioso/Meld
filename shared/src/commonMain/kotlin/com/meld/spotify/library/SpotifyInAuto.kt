package com.meld.spotify.library

import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyLibraryItem
import com.meld.spotify.SpotifyPlaylist
import com.meld.spotify.playback.SpotifyResolution
import com.meld.spotify.playback.SpotifyTrackResolver
import com.metrolist.shared.model.SongItem
import org.koin.mp.KoinPlatform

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
 * A list is matched to YouTube when it is opened, and only its first [MAX_TRACKS] tracks: a driver does
 * not scroll further, and matching a library of thousands would keep the car waiting.
 */
class SpotifyInAuto(
    private val store: SpotifyLibraryStore,
    private val resolver: SpotifyTrackResolver,
    private val connection: SpotifyConnection,
) {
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
     * The songs of the list [mediaId], or null when it is not one of Spotify's. Tracks without a YouTube
     * song are left out; a list that cannot be read is empty.
     */
    suspend fun songs(mediaId: String): List<SongItem>? {
        val collection =
            when {
                mediaId == LIKED -> store.collection(SpotifyCollectionType.LIKED, "")
                mediaId.startsWith(PLAYLIST) -> store.collection(SpotifyCollectionType.PLAYLIST, mediaId.removePrefix(PLAYLIST))
                else -> return null
            }
        return try {
            val tracks = collection.tracks.loadAll().mapNotNull { it.playableTrack }.take(MAX_TRACKS)
            resolver.resolveAll(tracks).mapNotNull { (it as? SpotifyResolution.Matched)?.song }.distinctBy { it.id }
        } catch (error: SpotifyError) {
            emptyList()
        }
    }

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
        private const val IMAGE_SIZE = 300

        /** Whether [mediaId] is a folder under [ROOT]. */
        fun isList(mediaId: String): Boolean = mediaId == LIKED || mediaId.startsWith(PLAYLIST)

        /** Null when Meld's Spotify side is not set up in this process. */
        fun instance(): SpotifyInAuto? = KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyInAuto>()
    }
}
