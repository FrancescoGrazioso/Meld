package com.meld.spotify.library

import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyError
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.parseDisplayCount
import com.metrolist.shared.ui.screens.LibraryFilter
import com.metrolist.shared.ui.screens.LibrarySortType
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
import org.koin.mp.KoinPlatform

/** The Spotify library as the app's own library screen shows it, each list with what has loaded so far. */
data class SpotifyInLibraryState(
    val session: SpotifyConnectionState,
    val playlists: SpotifyPagerState<SpotifyLibraryEntry> = SpotifyPagerState(),
    val albums: SpotifyPagerState<SpotifyLibraryEntry> = SpotifyPagerState(),
    val artists: SpotifyPagerState<SpotifyLibraryEntry> = SpotifyPagerState(),
) {
    val connected: Boolean get() = session is SpotifyConnectionState.Connected

    /** Whether the library offers the Spotify filter; an expired session keeps it as the way back to the sign-in. */
    val available: Boolean get() = connected || session is SpotifyConnectionState.Expired

    private fun lists(filter: LibraryFilter?) =
        when (filter) {
            null -> listOf(playlists, albums, artists)
            LibraryFilter.PLAYLISTS -> listOf(playlists)
            LibraryFilter.ALBUMS -> listOf(albums)
            LibraryFilter.ARTISTS -> listOf(artists)
            // Downloaded and Liked are upstream's filters of its own library: Spotify has no list of its own for them.
            LibraryFilter.TRACKS, LibraryFilter.PODCASTS, LibraryFilter.DOWNLOADED, LibraryFilter.LIKED -> emptyList()
        }

    /**
     * The Spotify rows under [filter], in Spotify's order: the liked songs, then playlists and folders,
     * albums and artists. The liked songs sit where the app's own liked songs do (everything and
     * playlists); under tracks and under liked they are shown only when [spotifyOnly], as there is nothing else to show.
     * With [mixedIn] off they are shown only when [spotifyOnly]: the Library's own list is left to the app's items.
     */
    fun entries(
        filter: LibraryFilter?,
        spotifyOnly: Boolean,
        query: String,
        likedTitle: String,
        mixedIn: Boolean = true,
    ): List<SpotifyLibraryEntry> {
        if (!connected || !(mixedIn || spotifyOnly)) return emptyList()
        val showsLiked =
            filter == null || filter == LibraryFilter.PLAYLISTS ||
                (spotifyOnly && (filter == LibraryFilter.TRACKS || filter == LibraryFilter.LIKED))
        val liked = listOfNotNull(SpotifyLibraryEntry(SpotifyLibraryEntryKind.LIKED, "", likedTitle).takeIf { showsLiked })
        val all = liked + lists(filter).flatMap { it.items }
        val term = query.trim()
        return if (term.isEmpty()) all else all.filter { it.matches(term) }
    }

    fun loading(filter: LibraryFilter?): Boolean = connected && lists(filter).any { it.loading || (!it.complete && it.error == null) }

    fun error(filter: LibraryFilter?): SpotifyError? = lists(filter).firstNotNullOfOrNull { it.error }.takeIf { connected }
}

/**
 * Feeds the app's library screen: once an account is connected every list is read to the end in
 * the background, so the screen never waits for Spotify and its search and sort cover everything.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyInLibrary(
    scope: CoroutineScope,
    private val store: SpotifyLibraryStore,
    connection: SpotifyConnection,
    /** When each list was last played in Meld, by its queue name ([queueSourceOf]): Spotify only knows of what it played. */
    lastPlays: StateFlow<Map<String, Long>> = MutableStateFlow(emptyMap()),
) {
    // Re-read with the store's generation so a new sign-in swaps in the new account's lists.
    val state: StateFlow<SpotifyInLibraryState> =
        store.generation
            .flatMapLatest {
                combine(
                    connection.state,
                    store.playlists(null).state,
                    store.albums().state,
                    store.artists().state,
                    lastPlays,
                ) { session, playlists, albums, artists, plays ->
                    // What was played last, wherever it was played.
                    fun SpotifyLibraryEntry.played(): SpotifyLibraryEntry {
                        val here = queueSource()?.let(plays::get) ?: return this
                        return if (here > (playedAt ?: 0)) copy(playedAt = here) else this
                    }
                    SpotifyInLibraryState(
                        session,
                        playlists.entries { it.toEntry().played() },
                        albums.entries { it.toEntry().played() },
                        artists.entries { it.toEntry().played() },
                    )
                }
            }.stateIn(scope, SharingStarted.Eagerly, SpotifyInLibraryState(connection.state.value))

    init {
        val connected = connection.state.map { it is SpotifyConnectionState.Connected }.distinctUntilChanged()
        scope.launch {
            combine(store.generation, connected) { _, isConnected -> isConnected }.collect { if (it) retry() }
        }
    }

    /** Continues every list from where it stopped; also the retry after a failed page. */
    fun retry() = pagers().forEach { it.loadAllInBackground() }

    fun refresh() {
        if (state.value.connected) pagers().forEach { it.refresh(all = true) }
    }

    private fun pagers() = listOf(store.playlists(null), store.albums(), store.artists())
}

/** The name the queue has for the list behind a library row, null for a row that is not one list of tracks. */
private fun SpotifyLibraryEntry.queueSource(): String? =
    when (kind) {
        SpotifyLibraryEntryKind.PLAYLIST -> queueSourceOf(SpotifyCollectionType.PLAYLIST, id)
        SpotifyLibraryEntryKind.ALBUM -> queueSourceOf(SpotifyCollectionType.ALBUM, id)
        SpotifyLibraryEntryKind.ARTIST -> queueSourceOf(SpotifyCollectionType.ARTIST, id)
        else -> null
    }

/** For a host whose library refresh is not part of its library screen (the desktop toolbar). */
fun refreshSpotifyInLibrary() {
    KoinPlatform.getKoin().getOrNull<SpotifyInLibrary>()?.refresh()
}

/** The cells of the library grid: the app's own items with the Spotify rows placed among them. */
class LibraryCells internal constructor(
    private val cells: List<Any>,
    /** Something other than rows stands for Spotify (progress, a failure, an expired session), so the library is not empty. */
    val hasStatus: Boolean = false,
) {
    val size: Int get() = cells.size
    val isEmpty: Boolean get() = cells.isEmpty() && !hasStatus

    /** The index into the app's own items, or -1 where the cell is a Spotify row. */
    fun index(cell: Int): Int = cells[cell] as? Int ?: -1

    fun entry(cell: Int): SpotifyLibraryEntry? = cells[cell] as? SpotifyLibraryEntry

    /** The grid key of a Spotify row, null for the app's own items. */
    fun key(cell: Int): String? = entry(cell)?.let { "spotify:${it.key}" }
}

/**
 * Places [entries] among [items], which the library has already sorted by [sort]. Where a Spotify row has what
 * the sort compares (its name, when it was added, when it was last played, how many songs it has, an album's
 * artist) the two are merged on it, and a row without it comes where the library puts its own items without:
 * after the others, whatever the direction. [playbackValues] are the library's own values for its items, where
 * the sort is by what was played.
 *
 * Spotify says nothing of the rest (when a playlist was last changed, how long it was listened to), and the
 * library's own order by hand is of its own items. There the Spotify rows come first in Spotify's order, which
 * is by what was last used: under "last updated" that is the nearest there is, so there the direction turns it
 * round. The liked songs always lead.
 */
fun libraryCells(
    items: List<YTItem>,
    entries: List<SpotifyLibraryEntry>,
    sort: LibrarySortType,
    descending: Boolean,
    playbackValues: Map<String, Long> = emptyMap(),
    hasStatus: Boolean = false,
): LibraryCells {
    val cells = ArrayList<Any>(entries.size + items.size)
    val (liked, rest) = entries.partition { it.kind == SpotifyLibraryEntryKind.LIKED }
    cells.addAll(liked)
    val key = librarySortKey(sort, playbackValues)
    if (key == null) {
        cells.addAll(if (sort == LibrarySortType.LAST_UPDATED && !descending) rest.asReversed() else rest)
        cells.addAll(items.indices)
    } else {
        key.merge(cells, items, rest, descending)
    }
    return LibraryCells(cells, hasStatus)
}

/** What a sort compares: on a Spotify row and on one of the app's items, null where there is nothing to compare. */
private class LibrarySortKey<T : Comparable<T>>(
    private val ofEntry: (SpotifyLibraryEntry) -> T?,
    private val ofItem: (YTItem) -> T?,
) {
    /** Adds [items], already in order, and [entries] to [cells] as one list in that order. */
    fun merge(
        cells: MutableList<Any>,
        items: List<YTItem>,
        entries: List<SpotifyLibraryEntry>,
        descending: Boolean,
    ) {
        val valued = entries.mapNotNull { entry -> ofEntry(entry)?.let { entry to it } }
        // Both sorts are stable: rows that compare equal keep Spotify's order.
        val sorted = if (descending) valued.sortedByDescending { it.second } else valued.sortedBy { it.second }
        var without: List<SpotifyLibraryEntry>? = entries.filter { ofEntry(it) == null }
        var next = 0
        items.forEachIndexed { index, item ->
            val value = ofItem(item)
            if (value == null) {
                // The library lists its items without a value last: every row that has one comes before them,
                // and the rows without one lead them.
                while (next < sorted.size) cells += sorted[next++].first
                without?.let(cells::addAll)
                without = null
            } else {
                while (next < sorted.size) {
                    val order = sorted[next].second.compareTo(value)
                    if (if (descending) order <= 0 else order >= 0) break
                    cells += sorted[next++].first
                }
            }
            cells += index
        }
        while (next < sorted.size) cells += sorted[next++].first
        without?.let(cells::addAll)
    }
}

private fun librarySortKey(
    sort: LibrarySortType,
    playbackValues: Map<String, Long>,
): LibrarySortKey<*>? =
    when (sort) {
        // The lowercased title is the key the library itself sorts by.
        LibrarySortType.NAME -> {
            LibrarySortKey({ it.name.lowercase() }, { it.title.lowercase() })
        }

        LibrarySortType.RECENTLY_ADDED -> {
            LibrarySortKey({ it.addedAt }, YTItem::libraryAddedAt)
        }

        LibrarySortType.RECENTLY_PLAYED -> {
            LibrarySortKey({ it.playedAt }, { playbackValues[if (it is PlaylistItem) it.id.removePrefix("VL") else it.id] })
        }

        // A folder counts playlists, not songs.
        LibrarySortType.SONG_COUNT -> {
            LibrarySortKey({ entry -> entry.count.takeIf { entry.kind != SpotifyLibraryEntryKind.FOLDER } }) { item ->
                when (item) {
                    is ArtistItem -> item.songCount
                    is AlbumItem -> item.songCount
                    is PlaylistItem -> parseDisplayCount(item.songCount)
                    else -> null
                }
            }
        }

        // An album row's second line is its artists, the first of them first.
        LibrarySortType.ARTIST -> {
            LibrarySortKey(
                { entry -> entry.detail?.lowercase().takeIf { entry.kind == SpotifyLibraryEntryKind.ALBUM } },
                { (it as? AlbumItem)?.artists?.firstOrNull()?.name?.lowercase() },
            )
        }

        else -> {
            null
        }
    }
