package com.meld.spotify.library

import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyLibraryItem
import com.meld.spotify.SpotifyPlaylist
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.playback.SpotifyPlayback
import com.metrolist.shared.model.ArtistTiny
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
 * items: one "Spotify" folder with the Liked Songs and every playlist of the library, and under each of
 * them its tracks.
 *
 * It works as the Spotify screens of the app do. A list shows its tracks as Spotify has them, name,
 * artists and cover, without asking YouTube anything, so it opens as fast as Spotify answers. Only a
 * track that is played is matched to a YouTube song, by the same [SpotifyPlayback] the screens use: the
 * queue starts with the track chosen and is fed with the ones after it as it plays.
 *
 * The car lists what the app's own lists hold, songs: a track is handed over as a song whose id says it is
 * Spotify's ([TRACK]), and [play] and [addToQueue] take it back before the app would treat it as a
 * YouTube song.
 */
class SpotifyInAuto(
    private val store: SpotifyLibraryStore,
    private val playback: SpotifyPlayback?,
    private val connection: SpotifyConnection,
    /** The order the user gave the lists of the folder, see [inUserOrder]; empty for the library's own. */
    private val order: () -> List<String> = { emptyList() },
) {
    /** Whether there is a Spotify folder to show at all. */
    val available: Boolean get() = playback != null && connection.state.value is SpotifyConnectionState.Connected

    /**
     * The Liked Songs, then the playlists in the library's order, those inside folders included; in the order
     * the user gave them where they gave one. Empty when they cannot be read.
     */
    suspend fun folders(likedSongsTitle: String): List<SpotifyAutoFolder> =
        try {
            libraryFolders(likedSongsTitle).inUserOrder(order(), SpotifyAutoFolder::mediaId)
        } catch (error: SpotifyError) {
            emptyList()
        }

    /** The same lists as the library has them, for the user to order them; throws a [SpotifyError] when they cannot be read. */
    suspend fun libraryFolders(likedSongsTitle: String): List<SpotifyAutoFolder> =
        listOf(SpotifyAutoFolder(LIKED, likedSongsTitle, null)) +
            playlists(null).distinctBy { it.id }.map { SpotifyAutoFolder(PLAYLIST + it.id, it.name, it.images.url(IMAGE_SIZE)) }

    /**
     * The first [MAX_TRACKS] tracks of the list [mediaId] as the car lists them, or null when it is not one
     * of Spotify's. A list that cannot be read is empty.
     */
    suspend fun tracks(mediaId: String): List<SongItem>? {
        val collection = collection(mediaId) ?: return null
        return try {
            firstTracks(collection).map { it.asListed() }
        } catch (error: SpotifyError) {
            emptyList()
        }
    }

    /**
     * Plays the list [listId] from the track the car knows as [songId], as tapping it in the app's own list
     * does. False when the two are not a Spotify list and one of its tracks, and the app is to go on.
     */
    fun play(
        listId: String,
        songId: String,
    ): Boolean {
        val collection = collection(listId) ?: return false
        val playback = playback ?: return false
        if (!songId.startsWith(TRACK)) return false
        val pager = collection.tracks
        val items = pager.state.value.items
        val tracks = items.mapNotNull { it.playableTrack }
        val start = tracks.indexOfFirst { it.id == songId.removePrefix(TRACK) }
        // Not among the tracks any more: the list changed under the car. Taken, so the app does not play the stand-in.
        if (start >= 0) playback.play(tracks, start, collection.info.value?.title, source = queueSource(listId), more = moreOf(pager, items))
        return true
    }

    /** Adds one track of a Spotify list to the queue; false as for [play]. */
    fun addToQueue(
        listId: String,
        songId: String,
    ): Boolean {
        val collection = collection(listId) ?: return false
        val playback = playback ?: return false
        if (!songId.startsWith(TRACK)) return false
        collection.tracks.state.value.items
            .firstNotNullOfOrNull { item -> item.playableTrack?.takeIf { it.id == songId.removePrefix(TRACK) } }
            ?.let { playback.addToQueue(listOf(it)) }
        return true
    }

    private fun queueSource(mediaId: String): String? =
        when {
            mediaId == LIKED -> queueSourceOf(SpotifyCollectionType.LIKED, "")
            mediaId.startsWith(PLAYLIST) -> queueSourceOf(SpotifyCollectionType.PLAYLIST, mediaId.removePrefix(PLAYLIST))
            else -> null
        }

    private fun collection(mediaId: String): SpotifyCollection? =
        when {
            mediaId == LIKED -> store.collection(SpotifyCollectionType.LIKED, "")
            mediaId.startsWith(PLAYLIST) -> store.collection(SpotifyCollectionType.PLAYLIST, mediaId.removePrefix(PLAYLIST))
            else -> null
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

    private fun SpotifyTrack.asListed() =
        SongItem(
            id = TRACK + id,
            title = name,
            thumbnail = album?.images?.url(IMAGE_SIZE),
            artists = artists.map { ArtistTiny(null, it.name) },
            album = null,
            duration = durationMs / 1000,
            isExplicit = explicit,
        )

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

        /** What the id of a listed track starts with: it is not a YouTube video. */
        const val TRACK = "meld-spotify-track:"
        const val MAX_TRACKS = 100
        private const val IMAGE_SIZE = 300

        /** Whether [mediaId] is a folder under [ROOT]. */
        fun isList(mediaId: String): Boolean = mediaId == LIKED || mediaId.startsWith(PLAYLIST)

        /** Null when Meld's Spotify side is not set up in this process. */
        fun instance(): SpotifyInAuto? = KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyInAuto>()
    }
}
