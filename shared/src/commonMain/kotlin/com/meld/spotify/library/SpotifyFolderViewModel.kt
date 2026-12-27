package com.meld.spotify.library

import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyLibraryItem
import com.meld.spotify.SpotifyPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class SpotifyLibraryEntryKind {
    LIKED,
    FOLDER,
    PLAYLIST,
    ALBUM,
    ARTIST,

    /** A list of tracks Meld made, see [SpotifyCollectionType.MIX]. */
    MIX,
}

/** A row of the Spotify library. [id] is the folder URI for a folder and empty for the liked songs, else the Spotify id. */
data class SpotifyLibraryEntry(
    val kind: SpotifyLibraryEntryKind,
    val id: String,
    val name: String,
    val detail: String? = null,
    val count: Int? = null,
    val imageUrl: String? = null,
    /** What Spotify calls an album: "album", "single", "ep" or "compilation". */
    val albumType: String? = null,
    /** For an entry of the user's library: when it was added, in milliseconds since 1970. What "date added" sorts by. */
    val addedAt: Long? = null,
    /** When it was last played, on Spotify or in Meld, whichever is later. What "recently played" sorts by. */
    val playedAt: Long? = null,
) {
    val key: String get() = "$kind:$id"

    fun matches(term: String): Boolean = name.contains(term, ignoreCase = true) || detail?.contains(term, ignoreCase = true) == true
}

/** [list] is everything loaded so far in Spotify's order; [entries] is what the search and sort leave of it. */
data class SpotifyFolderUiState(
    val session: SpotifyConnectionState,
    val byName: Boolean = false,
    val descending: Boolean = false,
    val query: String = "",
    val list: SpotifyPagerState<SpotifyLibraryEntry> = SpotifyPagerState(),
    val entries: List<SpotifyLibraryEntry> = emptyList(),
)

/**
 * One playlist folder of the Spotify library, or every new release for [SpotifyHomeShelf.NEW_RELEASES_LIST]:
 * a list of the same kind, searched and sorted the same way. It lives as long as [scope], which is the screen's;
 * [sort] (by name, descending) and [search] are what the screen kept from the last time it was shown.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyFolderViewModel(
    scope: CoroutineScope,
    private val store: SpotifyLibraryStore,
    connection: SpotifyConnection,
    private val folderUri: String,
    sort: Pair<Boolean, Boolean> = false to false,
    search: String = "",
) {
    private val query = MutableStateFlow(search)
    private val order = MutableStateFlow(sort)
    private val connected = connection.state.map { it is SpotifyConnectionState.Connected }.distinctUntilChanged()
    private val source: Source<*> get() =
        if (folderUri == SpotifyHomeShelf.NEW_RELEASES_LIST) {
            Source(store.newReleases(), SpotifyAlbum::toEntry)
        } else {
            Source(store.playlists(folderUri), SpotifyLibraryItem::toEntry)
        }
    private val pager get() = source.pager

    // Re-read with the store's generation so a new sign-in swaps in the new account's list.
    private val list = store.generation.flatMapLatest { source.entries() }

    val state: StateFlow<SpotifyFolderUiState> =
        combine(connection.state, order, query, list, ::uiState).stateIn(
            scope,
            SharingStarted.Eagerly,
            // What the store already holds: a screen that comes back draws its list, and so keeps its scroll, in the first frame.
            uiState(connection.state.value, sort, search, source.current()),
        )

    init {
        scope.launch {
            // The list is short, so it is read to the end: search and sort then cover the whole folder.
            combine(store.generation, connected) { _, connected -> connected }
                .collect { if (it) pager.loadAllInBackground() }
        }
    }

    private fun uiState(
        session: SpotifyConnectionState,
        order: Pair<Boolean, Boolean>,
        query: String,
        list: SpotifyPagerState<SpotifyLibraryEntry>,
    ) = SpotifyFolderUiState(session, order.first, order.second, query, list, list.items.shown(query, order.first, order.second))

    fun setSort(
        byName: Boolean,
        descending: Boolean,
    ) {
        order.value = byName to descending
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun retry() = pager.loadAllInBackground()

    fun refresh() = pager.refresh(all = true)
}

/** A list of the store and how its items become rows. */
private class Source<T>(
    val pager: SpotifyPager<T>,
    private val toEntry: (T) -> SpotifyLibraryEntry,
) {
    fun current() = pager.state.value.entries(toEntry)

    fun entries() = pager.state.map { it.entries(toEntry) }
}

// Spotify can repeat an item across pages when the library changes while it is being read.
internal fun <T> SpotifyPagerState<T>.entries(transform: (T) -> SpotifyLibraryEntry) =
    map { items -> items.map(transform).distinctBy(SpotifyLibraryEntry::key) }

private fun List<SpotifyLibraryEntry>.shown(
    query: String,
    byName: Boolean,
    descending: Boolean,
): List<SpotifyLibraryEntry> {
    val term = query.trim()
    val found = if (term.isEmpty()) this else filter { it.matches(term) }
    val sorted = if (byName) found.sortedBy { it.name.lowercase() } else found
    return if (descending) sorted.asReversed() else sorted
}

// Sizes are asked for in the pixels of the densest screens: a 56 dp row is about 170 px wide, a card of the
// home screen or a tile about 480. Spotify has three sizes of most images, near 64, 300 and 640.
private const val ROW_IMAGE_SIZE = 300
internal const val CARD_IMAGE_SIZE = 640

internal fun SpotifyLibraryItem.toEntry(imageSize: Int = ROW_IMAGE_SIZE): SpotifyLibraryEntry =
    when (this) {
        is SpotifyLibraryItem.Folder -> {
            SpotifyLibraryEntry(
                kind = SpotifyLibraryEntryKind.FOLDER,
                id = folder.uri,
                name = folder.name,
                count = folder.childCount,
                addedAt = folder.library?.addedAt,
                playedAt = folder.library?.playedAt,
            )
        }

        is SpotifyLibraryItem.Playlist -> {
            SpotifyLibraryEntry(
                kind = SpotifyLibraryEntryKind.PLAYLIST,
                id = playlist.id,
                name = playlist.name,
                detail = playlist.ownerName,
                count = playlist.trackCount,
                imageUrl = playlist.images.url(imageSize),
                addedAt = playlist.library?.addedAt,
                playedAt = playlist.library?.playedAt,
            )
        }
    }

internal fun SpotifyAlbum.toEntry(imageSize: Int = ROW_IMAGE_SIZE) =
    SpotifyLibraryEntry(
        kind = SpotifyLibraryEntryKind.ALBUM,
        id = id,
        name = name,
        detail = artists.joinToString { it.name }.ifEmpty { null },
        imageUrl = images.url(imageSize),
        albumType = type,
        addedAt = library?.addedAt,
        playedAt = library?.playedAt,
    )

/** A playlist that is not from the user's library: one an artist made, or one the artist is on. */
internal fun SpotifyPlaylist.toEntry(imageSize: Int = ROW_IMAGE_SIZE) =
    SpotifyLibraryEntry(
        kind = SpotifyLibraryEntryKind.PLAYLIST,
        id = id,
        name = name,
        detail = ownerName,
        count = trackCount,
        imageUrl = images.url(imageSize),
    )

internal fun SpotifyArtist.toEntry(imageSize: Int = ROW_IMAGE_SIZE) =
    SpotifyLibraryEntry(
        kind = SpotifyLibraryEntryKind.ARTIST,
        id = id,
        name = name,
        imageUrl = images.url(imageSize),
        addedAt = library?.addedAt,
        playedAt = library?.playedAt,
    )

/** Shared with the artist page, whose albums are rows of the same kind. */
internal fun SpotifyAlbum.toLibraryEntry(): SpotifyLibraryEntry = toEntry().copy(detail = releaseDate?.take(4))
