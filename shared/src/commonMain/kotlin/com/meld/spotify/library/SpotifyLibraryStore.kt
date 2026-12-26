package com.meld.spotify.library

import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyImage
import com.meld.spotify.SpotifyLibraryItem
import com.meld.spotify.SpotifyPage
import com.meld.spotify.SpotifyPlaylist
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.SpotifyTrackItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/**
 * What the header of a track list shows. [albums] is only filled for an artist; [description], [ownerId] and
 * what Spotify says the user may edit only for a playlist.
 */
data class SpotifyCollectionInfo(
    val title: String,
    val owner: String? = null,
    val imageUrl: String? = null,
    val trackCount: Int? = null,
    val albums: List<SpotifyAlbum> = emptyList(),
    val relatedArtists: List<SpotifyArtist> = emptyList(),
    // An artist's page, beyond its albums: the rest of what Spotify shows there.
    val singles: List<SpotifyAlbum> = emptyList(),
    val compilations: List<SpotifyAlbum> = emptyList(),
    val appearsOn: List<SpotifyAlbum> = emptyList(),
    val playlists: List<SpotifyPlaylist> = emptyList(),
    val featuredOn: List<SpotifyPlaylist> = emptyList(),
    val about: String? = null,
    val monthlyListeners: Long? = null,
    val description: String? = null,
    val ownerId: String? = null,
    val canEditItems: Boolean? = null,
    val canEditDetails: Boolean? = null,
)

class SpotifyCollection internal constructor(
    internal val mutableInfo: MutableStateFlow<SpotifyCollectionInfo?>,
    val tracks: SpotifyPager<SpotifyTrackItem>,
) {
    val info: StateFlow<SpotifyCollectionInfo?> get() = mutableInfo
}

// shortcut: nothing is evicted, add a size bound if memory use of very large libraries becomes a problem.

/**
 * Everything read from Spotify in this session, so reopening a screen does not ask again. Emptied
 * whenever the account connects or disconnects; [generation] then changes so screens pick up the
 * new lists. [scope] must be a supervisor scope: a failed page must not cancel the others.
 */
class SpotifyLibraryStore(
    private val library: SpotifyLibrary,
    connection: SpotifyConnection,
    private val scope: CoroutineScope,
    /** The mix of that id, or null when there is none to make just now. */
    private val mixes: suspend (id: String) -> SpotifyMix? = { null },
) {
    private val cache = MutableStateFlow(emptyMap<String, Any>())
    private val mutableGeneration = MutableStateFlow(0)

    val generation: StateFlow<Int> = mutableGeneration.asStateFlow()

    init {
        scope.launch {
            connection.state
                .map { it is SpotifyConnectionState.Connected }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    cache.value = emptyMap()
                    mutableGeneration.update { it + 1 }
                }
        }
    }

    fun playlists(folderUri: String?): SpotifyPager<SpotifyLibraryItem> =
        cached("playlists:${folderUri.orEmpty()}") { SpotifyPager(scope) { library.playlists(folderUri, it) } }

    fun albums(): SpotifyPager<SpotifyAlbum> = cached("albums") { SpotifyPager(scope) { library.albums(it) } }

    fun artists(): SpotifyPager<SpotifyArtist> = cached("artists") { SpotifyPager(scope) { library.artists(it) } }

    fun newReleases(): SpotifyPager<SpotifyAlbum> = cached("new-releases") { SpotifyPager(scope) { library.newReleases(it) } }

    fun collection(
        type: SpotifyCollectionType,
        id: String,
    ): SpotifyCollection =
        cached("$type:$id") {
            val info = MutableStateFlow<SpotifyCollectionInfo?>(null)
            SpotifyCollection(info, SpotifyPager(scope) { offset -> page(type, id, offset, info) })
        }

    /** The playlist's track list if a screen has asked for it in this session; an edit is mirrored there. */
    internal fun cachedPlaylist(id: String): SpotifyCollection? = cache.value["${SpotifyCollectionType.PLAYLIST}:$id"] as? SpotifyCollection

    /** Mirrors an edit of the playlist [id] in every loaded level of the playlist tree. */
    @Suppress("UNCHECKED_CAST")
    internal suspend fun editPlaylistEntry(
        id: String,
        transform: (SpotifyPlaylist) -> SpotifyPlaylist,
    ) {
        fun edited(item: SpotifyLibraryItem): SpotifyLibraryItem {
            val playlist = (item as? SpotifyLibraryItem.Playlist)?.playlist?.takeIf { it.id == id } ?: return item
            return SpotifyLibraryItem.Playlist(transform(playlist))
        }
        cache.value.filterKeys { it.startsWith("playlists:") }.values.forEach { pager ->
            (pager as SpotifyPager<SpotifyLibraryItem>).edit { it.map(::edited) }
        }
    }

    /** Mirrors a like or un-like Meld sent to Spotify in the cached Liked Songs, newest first as Spotify lists them. */
    suspend fun likedSongsChanged(
        added: List<SpotifyTrack>,
        removedIds: Set<String>,
    ) {
        val liked = cache.value["${SpotifyCollectionType.LIKED}:"] as? SpotifyCollection ?: return
        val addedIds = added.mapTo(hashSetOf()) { it.id }
        liked.tracks.edit { items ->
            added.map { SpotifyTrackItem(null, it.uri, null, it) } +
                items.filterNot { item -> item.track?.id.let { it in removedIds || it in addedIds } }
        }
    }

    private suspend fun page(
        type: SpotifyCollectionType,
        id: String,
        offset: Int,
        info: MutableStateFlow<SpotifyCollectionInfo?>,
    ): SpotifyPage<SpotifyTrackItem> =
        when (type) {
            SpotifyCollectionType.LIKED -> {
                library.likedSongs(offset)
            }

            SpotifyCollectionType.PLAYLIST -> {
                val page = library.playlist(id, offset)
                val playlist = page.playlist
                info.value =
                    SpotifyCollectionInfo(
                        title = playlist.name,
                        owner = playlist.ownerName,
                        imageUrl = playlist.images.url(HEADER_IMAGE_SIZE),
                        trackCount = playlist.trackCount ?: page.tracks.total,
                        description = playlist.description,
                        ownerId = playlist.ownerId,
                        canEditItems = playlist.canEditItems,
                        canEditDetails = playlist.canEditDetails,
                    )
                page.tracks
            }

            SpotifyCollectionType.ALBUM -> {
                val album = library.album(id)
                info.value =
                    SpotifyCollectionInfo(
                        title = album.name,
                        owner = album.artists.joinToString { it.name }.ifEmpty { null },
                        imageUrl = album.images.url(HEADER_IMAGE_SIZE),
                        trackCount = album.tracks.size,
                    )
                album.tracks.asPage()
            }

            SpotifyCollectionType.MIX -> {
                val mix = mixes(id)
                info.value = mix?.let { SpotifyCollectionInfo(title = it.title, imageUrl = it.imageUrl, trackCount = it.tracks.size) }
                mix?.tracks.orEmpty().asPage()
            }

            SpotifyCollectionType.ARTIST -> {
                val overview = library.artist(id)
                info.value =
                    SpotifyCollectionInfo(
                        title = overview.artist.name,
                        imageUrl = overview.artist.images.url(HEADER_IMAGE_SIZE),
                        albums = overview.albums,
                        relatedArtists = overview.relatedArtists,
                        singles = overview.singles,
                        compilations = overview.compilations,
                        appearsOn = overview.appearsOn,
                        playlists = overview.playlists,
                        featuredOn = overview.featuredOn,
                        about = overview.biography,
                        monthlyListeners = overview.monthlyListeners,
                    )
                overview.topTracks.asPage()
            }
        }

    private fun List<SpotifyTrack>.asPage() = SpotifyPage(map { SpotifyTrackItem(null, it.uri, null, it) }, size, null)

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> cached(
        key: String,
        create: () -> T,
    ): T {
        cache.value[key]?.let { return it as T }
        val created = create()
        return cache.updateAndGet { if (key in it) it else it + (key to created) }.getValue(key) as T
    }

    private companion object {
        // The header is nearly as wide as a phone screen; 640 is the largest Spotify has.
        const val HEADER_IMAGE_SIZE = 640
    }
}

/** The smallest image at least [minSize] wide, else the largest one; Spotify does not order them reliably. */
fun List<SpotifyImage>.url(minSize: Int): String? =
    (filter { (it.width ?: 0) >= minSize }.minByOrNull { it.width ?: 0 } ?: maxByOrNull { it.width ?: 0 })?.url
