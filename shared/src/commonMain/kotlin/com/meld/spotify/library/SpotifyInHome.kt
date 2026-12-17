package com.meld.spotify.library

import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.snapshotFlow
import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyBrowseCategory
import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyHomeFeed
import com.meld.spotify.SpotifyHomeItem
import com.meld.spotify.SpotifyLibraryItem
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform

/**
 * One row of cards on the home screen. [title] is null for [NEW_RELEASES] and where neither the section nor the
 * feed names one. [compact] is the first block, which Spotify shows as a grid of small tiles: its shortcuts.
 */
data class SpotifyHomeShelf(
    val key: String,
    val title: String?,
    val entries: List<SpotifyLibraryEntry>,
    val compact: Boolean = false,
    /** Whom a row made by Meld is about, for its title: the artist of [LIKE_LISTENED]. */
    val subject: String? = null,
    /**
     * What the row is known by in the order the user gives the rows, see [inUserOrder]. A row of Spotify's is
     * known by its section, which is the same at every visit while its place and its title are not ("Good
     * morning", "More like X"); a row Meld makes by its [key].
     */
    val orderName: String = key,
) {
    companion object {
        const val NEW_RELEASES = "new-releases"

        /**
         * What a [com.metrolist.shared.ui.navigation.SpotifyFolderScreen] is opened with to list every new
         * release, the row showing only the first of them. Not an address of Spotify's: no folder has it.
         */
        const val NEW_RELEASES_LIST = "meld:new-releases"

        /** The cards of the rows that had only one, gathered. */
        const val MORE = "more"

        /** Artists like one the user plays a lot, see [SpotifyFromListening]. */
        const val LIKE_LISTENED = "like-listened"

        /** What the artists the user plays released lately, see [SpotifyFromListening]. */
        const val NEW_FROM_LISTENED = "new-from-listened"

        /** The mixes Meld makes, see [SpotifyFromListening]. */
        const val MIXES = "mixes-listened"

        /** Albums the user plays a few songs of, see [SpotifyFromListening]. */
        const val FINISH_ALBUMS = "finish-albums"
    }
}

/** Spotify's part of the home screen. [shelves] is empty unless it is switched on and an account is connected. */
data class SpotifyInHomeState(
    val session: SpotifyConnectionState,
    val enabled: Boolean = true,
    val shelves: List<SpotifyHomeShelf> = emptyList(),
    val error: SpotifyError? = null,
    /** Spotify has answered for this account at least once. */
    val loaded: Boolean = false,
    /** Spotify's categories, as chips over the rows; empty when they could not be read. */
    val categories: List<SpotifyBrowseCategory> = emptyList(),
    /** The category whose page the rows are, null for the home feed. */
    val selected: SpotifyBrowseCategory? = null,
) {
    val expired: Boolean get() = enabled && session is SpotifyConnectionState.Expired

    /**
     * Whether Spotify stands in for the app's own recommendations, for a user who [wanted] the home
     * screen that way. It does while its rows are up and while the first answer is awaited, so that
     * nothing else flashes by; never when there is nothing of Spotify to show, so a session that
     * expired, a feed that failed or came back empty, leave the usual home screen.
     */
    fun replacesHome(wanted: Boolean): Boolean =
        wanted && enabled && session is SpotifyConnectionState.Connected && (shelves.isNotEmpty() || (!loaded && error == null))
}

/** How long the home screen waits for the rows made from the user's listening before it goes on without them. */
private const val FROM_LISTENING_WAIT_MILLIS = 8_000L

/** As many chips as a row is worth scrolling through. */
private const val MAX_CATEGORIES = 24

private val OWN_HOME_SHELVES = setOf("speed_dial", "keep_listening", "forgotten_favorites")

/**
 * Whether a row of the app's home screen, by its key, stays on a Spotify-only home: only the rows made
 * of the user's own listening. Everything else there is YouTube Music's, the rows of its chips included.
 */
fun staysOnSpotifyOnlyHome(shelfKey: String): Boolean = shelfKey in OWN_HOME_SHELVES

/**
 * Loads the Spotify home feed once an account is connected and [enabled] says the home screen
 * shows it, and keeps it for the session: a new sign-in starts over, [refresh] asks again while
 * what was loaded stays up. A failure leaves an [SpotifyInHomeState.error] and whatever was loaded before.
 * [newReleases] is optional content: when it fails the feed is shown without it.
 */
class SpotifyInHome(
    scope: CoroutineScope,
    connection: SpotifyConnection,
    enabled: Flow<Boolean>,
    private val home: suspend () -> SpotifyHomeFeed,
    private val newReleases: suspend () -> List<SpotifyAlbum>,
    private val categories: suspend () -> List<SpotifyBrowseCategory> = { emptyList() },
    private val browse: suspend (uri: String) -> SpotifyHomeFeed = { throw SpotifyError.Changed("No browse pages here") },
    /** Rows made from what the user plays here; they are extras, and a feed without them is still the feed. */
    private val fromListening: suspend () -> List<SpotifyHomeShelf> = { emptyList() },
    /** The order the user gave the rows of the home feed, see [inUserOrder]; empty for the feed's own. */
    order: Flow<List<String>> = flowOf(emptyList()),
    /** The rows of the home feed the user turned off, by [SpotifyHomeShelf.orderName]: left out of [state], not of [feedRows]. */
    off: Flow<Set<String>> = flowOf(emptySet()),
) {
    private data class Content(
        val shelves: List<SpotifyHomeShelf> = emptyList(),
        val error: SpotifyError? = null,
        val loaded: Boolean = false,
        val categories: List<SpotifyBrowseCategory> = emptyList(),
        val selected: SpotifyBrowseCategory? = null,
    )

    private val selection = MutableStateFlow<SpotifyBrowseCategory?>(null)

    private val content = MutableStateFlow(Content())
    private val requests = MutableStateFlow(0)
    private val feed = MutableStateFlow<List<SpotifyHomeShelf>>(emptyList())

    /**
     * The rows of the home feed as they last came, in the feed's own order, for the user to order them: also
     * while the home screen shows the page of a category, whose rows are not these. Empty until the feed
     * has loaded for this account. The rows that are turned off are among them, to be turned on again.
     */
    val feedRows: StateFlow<List<SpotifyHomeShelf>> = feed

    val state: StateFlow<SpotifyInHomeState> =
        combine(connection.state, enabled, content, order, off) { session, isEnabled, loaded, placed, hidden ->
            val shown = isEnabled && session is SpotifyConnectionState.Connected
            // The order is of the home feed: the page of a category has rows of its own, all of them and in Spotify's order.
            val rows =
                if (loaded.selected == null) {
                    loaded.shelves.filterNot { it.orderName in hidden }.inUserOrder(placed, SpotifyHomeShelf::orderName)
                } else {
                    loaded.shelves
                }
            SpotifyInHomeState(
                session,
                isEnabled,
                if (shown) rows else emptyList(),
                loaded.error.takeIf { shown },
                loaded.loaded,
                if (shown) loaded.categories else emptyList(),
                loaded.selected.takeIf { shown },
            )
        }.stateIn(scope, SharingStarted.Eagerly, SpotifyInHomeState(connection.state.value, enabled = false))

    init {
        val connected = connection.state.map { it is SpotifyConnectionState.Connected }.distinctUntilChanged()
        scope.launch {
            // Only this collector touches them, one value at a time.
            var account = false
            var loaded: Pair<Int, SpotifyBrowseCategory?>? = null
            combine(connected, enabled.distinctUntilChanged(), requests, selection) { isConnected, isEnabled, request, picked ->
                Triple(isConnected, isEnabled, request to picked)
            }.collectLatest { (isConnected, isEnabled, request) ->
                if (isConnected != account) {
                    account = isConnected
                    loaded = null
                    content.value = Content()
                    feed.value = emptyList()
                    selection.value = null
                }
                if (!isConnected || !isEnabled || loaded == request) return@collectLatest
                try {
                    val picked = request.second
                    // The rows shown stay up until the new ones are in: an empty moment would bring the usual home back.
                    val shelves = if (picked == null) load() else browse(picked.uri).shelves()
                    // Every chip is a category of music: a page with nothing to show is Spotify having changed, and
                    // is reported as that. Showing an empty page would bring the usual home back.
                    if (picked != null && shelves.isEmpty()) throw SpotifyError.Changed("Empty page for ${picked.uri}")
                    val chips = content.value.categories.ifEmpty { readCategories() }
                    content.value = Content(shelves, loaded = true, categories = chips, selected = picked)
                    if (picked == null) feed.value = shelves
                    loaded = request
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (failure: Exception) {
                    // Anything that is not a SpotifyError is a bug in reading the response: shown as such, never as raw text.
                    val error = failure as? SpotifyError ?: SpotifyError.Changed("Unexpected failure", failure)
                    content.update { it.copy(error = error) }
                }
            }
        }
    }

    /** Asks Spotify again; also the retry after a failure. */
    fun refresh() = requests.update { it + 1 }

    /** Shows the page of [category] in place of the home feed, or the home feed again for null. */
    fun select(category: SpotifyBrowseCategory?) {
        selection.value = category
    }

    /** The chips are an extra: a home feed without them is still the home feed. */
    private suspend fun readCategories(): List<SpotifyBrowseCategory> =
        try {
            categories().take(MAX_CATEGORIES)
        } catch (_: SpotifyError) {
            emptyList()
        }

    private suspend fun load(): List<SpotifyHomeShelf> =
        coroutineScope {
            val releases =
                async {
                    try {
                        newReleases()
                    } catch (_: SpotifyError) {
                        emptyList()
                    }
                }
            // Asked for alongside the feed and waited for only so long: the home screen is not held up by them.
            val listening = async { withTimeoutOrNull(FROM_LISTENING_WAIT_MILLIS) { fromListening() }.orEmpty() }
            val shelves = home().shelves()
            val albums = releases.await().map(SpotifyAlbum::toEntry).distinctBy { it.key }
            val released = albums.mapTo(hashSetOf()) { it.key }
            // An album of the followed artists' row is not shown again in the row of the artists played.
            val own =
                listening.await().mapNotNull { shelf ->
                    if (shelf.key != SpotifyHomeShelf.NEW_FROM_LISTENED) return@mapNotNull shelf
                    shelf.copy(entries = shelf.entries.filterNot { it.key in released }).takeIf { it.entries.size > 1 }
                }
            // Right under the first row, where the old app had the new releases: at the end nobody finds them.
            shelves.take(1) + listOfNotNull(SpotifyHomeShelf(SpotifyHomeShelf.NEW_RELEASES, null, albums).takeIf { albums.isNotEmpty() }) + own + shelves.drop(1)
        }
}

/**
 * The feed as rows of cards. The parser has already left out what the app has no screen for
 * (episodes, shows, unknown kinds) and the sections that this empties.
 *
 * Spotify sends some rows in pieces, one card each under the same title ("More like X" twice): they are
 * put back together. A row left with a single card is not shown on its own, a whole row for one album
 * being mostly empty space: those cards make one last row together, [SpotifyHomeShelf.MORE]. A single
 * such card has no row to go to and is left out. The first row stays whatever its number.
 */
internal fun SpotifyHomeFeed.shelves(): List<SpotifyHomeShelf> {
    val byTitle = LinkedHashMap<String, SpotifyHomeShelf>()
    sections.forEachIndexed { index, section ->
        val title = section.title ?: greeting
        // Spotify can repeat an item within a section, and a card is keyed by what it opens.
        val shelf =
            SpotifyHomeShelf(
                key = "$index:${section.uri}",
                title = title,
                entries = section.items.map { it.toEntry() }.distinctBy { it.key },
                compact = index == 0,
                // A section Spotify sends without a name of its own is known by its title, which is all there is.
                orderName = section.uri.ifBlank { title.orEmpty().trim().lowercase() }.ifBlank { "$index" }.asOrderName(),
            )
        val slot = title?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && !shelf.compact } ?: shelf.key
        byTitle[slot] = byTitle[slot]?.let { first -> first.copy(entries = (first.entries + shelf.entries).distinctBy { it.key }) } ?: shelf
    }
    val (rows, alone) = byTitle.values.partition { it.compact || it.entries.size > 1 }
    val shown = rows.flatMapTo(hashSetOf()) { row -> row.entries.map { it.key } }
    val gathered = alone.flatMap { it.entries }.distinctBy { it.key }.filterNot { it.key in shown }
    return if (gathered.size > 1) rows + SpotifyHomeShelf(SpotifyHomeShelf.MORE, null, gathered) else rows
}

private fun SpotifyHomeItem.toEntry(): SpotifyLibraryEntry =
    when (this) {
        is SpotifyHomeItem.Playlist -> SpotifyLibraryItem.Playlist(playlist).toEntry(CARD_IMAGE_SIZE)
        is SpotifyHomeItem.Album -> album.toEntry(CARD_IMAGE_SIZE)
        is SpotifyHomeItem.Artist -> artist.toEntry(CARD_IMAGE_SIZE)
    }

/**
 * Whether the home screen is Spotify's just now, see [SpotifyInHomeState.replacesHome]. The app's home
 * follows it to drop a chip picked earlier: the chips are not shown there, and a picked one would go on
 * replacing the user's own rows with nothing to un-pick it.
 */
fun spotifyOnlyHome(): Flow<Boolean> {
    val home = KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyInHome>() ?: return flowOf(false)
    return combine(home.state, snapshotFlow { Settings.shared.meldHomeSpotifyOnly }) { state, wanted -> state.replacesHome(wanted) }
        .distinctUntilChanged()
}

/** Where the app's own home refresh also refreshes the Spotify rows. */
fun refreshSpotifyInHome() {
    KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyInHome>()?.refresh()
}
