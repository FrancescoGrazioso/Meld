package com.meld.spotify.ui

import com.metrolist.shared.generated.resources.meld_home_finish_albums
import com.metrolist.shared.generated.resources.meld_home_mixes
import com.metrolist.shared.generated.resources.meld_home_new_from_listened
import com.metrolist.shared.generated.resources.meld_home_more_like
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meld.spotify.library.SpotifyHomeShelf
import com.meld.spotify.library.SpotifyInHome
import com.meld.spotify.library.SpotifyLibraryEntry
import com.meld.spotify.library.staysOnSpotifyOnlyHome
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.import_provider_spotify
import com.metrolist.shared.generated.resources.meld_spotify_more_for_you
import com.metrolist.shared.generated.resources.new_releases
import com.metrolist.shared.ui.components.ChipShelf
import com.metrolist.shared.ui.components.DesktopHorizontalScrollControls
import com.metrolist.shared.ui.components.SectionTitle
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.navigation.LocalNavigator
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.navigation.SpotifyFolderScreen
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.navigation.SpotifySettingsScreen
import com.metrolist.shared.ui.screens.HomeShelf
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform

/**
 * Meld's part of the app's home screen: the Spotify feed as rows of cards, or the one row that
 * stands for it when the session expired or it did not load. [None] leaves the screen as it is.
 */
@Stable
class HomeExtras internal constructor(
    private val shelves: List<SpotifyHomeShelf> = emptyList(),
    private val status: (@Composable () -> Unit)? = null,
    private val onOpen: (Screen) -> Unit = {},
    /** Spotify's categories, where they stand in for the app's own chips: on a Spotify-only home. */
    private val chips: (@Composable () -> Unit)? = null,
    /** Spotify stands in for the app's own recommendations, see [SpotifyInHomeState.replacesHome]. */
    val spotifyOnly: Boolean = false,
) {
    /** The app's own rows that the home screen shows: all of them, or those that stay on a Spotify-only home. */
    fun shelves(all: List<HomeShelf>): List<HomeShelf> = if (spotifyOnly) all.filter { staysOnSpotifyOnlyHome(it.key) } else all

    /** The home screen's "load more", or null on a Spotify-only home, where more would only be rows that are not shown. */
    fun loadMore(onLoadMore: (() -> Unit)?): (() -> Unit)? = onLoadMore.takeUnless { spotifyOnly }

    /**
     * What a host puts above the rows: YouTube Music's chips, its loading and error rows, and the card of the
     * year's Wrapped. On a Spotify-only home the chips are Spotify's and the state is that of the Spotify rows,
     * so of the host's own only what [staysAboveSpotifyOnlyHome] is left: the card is the app's, not YouTube
     * Music's, and is shown wherever the host shows it.
     */
    fun header(header: HomeHeader?): HomeHeader? {
        if (!spotifyOnly) return header
        return { horizontalShelves ->
            // The Spotify rows arrive after the app's own, and so may the host's card: without something that
            // is first from the start, the list stays on what it showed first (the Speed dial) and opens
            // scrolled down to it.
            item(key = "spotify_home_top", contentType = "spotify_home_top") { Spacer(Modifier.fillMaxWidth().height(1.dp)) }
            chips?.let { chips -> item(key = "spotify_home_chips", contentType = "spotify_home_chips") { chips() } }
            header?.invoke(OnlyItems(this, ::staysAboveSpotifyOnlyHome), horizontalShelves)
        }
    }

    /** The Spotify rows as items of the home list. They come first: Spotify is what Meld is opened for. */
    fun items(
        scope: LazyListScope,
        isWide: Boolean,
    ) {
        status?.let { status ->
            scope.item(key = "spotify_home_status", contentType = "spotify_home_status") { HomeFrame(isWide, inset = true) { status() } }
        }
        scope.items(shelves, key = { "spotify_home_${it.key}" }, contentType = { "spotify_home_shelf" }) { shelf ->
            HomeFrame(isWide, inset = false) { if (shelf.compact) SpotifyShortcuts(shelf, isWide, onOpen) else SpotifyShelf(shelf, isWide, onOpen) }
        }
    }

    companion object {
        val None = HomeExtras()

        /** A Spotify-only home whose feed has not arrived yet. */
        internal val Waiting = HomeExtras(spotifyOnly = true)
    }
}

/** What a host puts above the rows of the home screen, told whether its shelves scroll sideways. */
typealias HomeHeader = LazyListScope.(horizontalShelves: Boolean) -> Unit

/**
 * Whether an item a host puts above the rows, by its key, stays on a Spotify-only home: the card of the
 * year's Wrapped, which every host that has it names so.
 */
internal fun staysAboveSpotifyOnlyHome(key: Any?): Boolean = key == "wrapped_card"

/** A list that takes the single items whose key [keeps] says to and drops everything else put in it. */
private class OnlyItems(
    private val list: LazyListScope,
    private val keeps: (key: Any?) -> Boolean,
) : LazyListScope {
    override fun item(
        key: Any?,
        contentType: Any?,
        content: @Composable LazyItemScope.() -> Unit,
    ) {
        if (keeps(key)) list.item(key, contentType, content)
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
    ) = Unit

    override fun stickyHeader(
        key: Any?,
        contentType: Any?,
        content: @Composable LazyItemScope.(Int) -> Unit,
    ) = Unit
}

/**
 * The Spotify side of the home screen, or [HomeExtras.None] while there is nothing to show: no
 * account, the feed switched off in the Spotify settings, or the feed still loading. It holds the
 * app's own recommendations back only on the Spotify-only home the user can ask for in the settings.
 *
 * [onOpen] opens a Spotify route; a host that provides upstream's [LocalNavigator] leaves it out.
 */
@Composable
fun spotifyHomeExtras(onOpen: ((Screen) -> Unit)? = null): HomeExtras {
    val home = remember { KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyInHome>() } ?: return HomeExtras.None
    val state by home.state.collectAsState()
    val error = state.error
    val spotifyOnly = state.replacesHome(Settings.shared.meldHomeSpotifyOnly)
    if (!state.expired && error == null && state.shelves.isEmpty()) return if (spotifyOnly) HomeExtras.Waiting else HomeExtras.None

    val open by rememberUpdatedState(onOpen ?: LocalNavigator.current::navigate)
    return remember(home, state, spotifyOnly) {
        HomeExtras(
            spotifyOnly = spotifyOnly,
            chips =
                if (spotifyOnly && state.categories.isNotEmpty()) {
                    {
                        ChipShelf(
                            options = state.categories,
                            selectedOption = state.selected,
                            onSelectionChange = home::select,
                            label = { it.title },
                        )
                    }
                } else {
                    null
                },
            shelves = state.shelves,
            status =
                when {
                    state.expired -> {
                        { SpotifyExpiredRow { open(SpotifySettingsScreen) } }
                    }

                    error != null -> {
                        { SpotifyFailureRow(error, home::refresh) }
                    }

                    else -> {
                        null
                    }
                },
            onOpen = { open(it) },
        )
    }
}

/** Centres a home row the way the app's own shelves are, with their side margin when [inset]. */
@Composable
private fun HomeFrame(
    isWide: Boolean,
    inset: Boolean,
    content: @Composable () -> Unit,
) {
    val margin = if (isWide) 24.dp else 16.dp
    Box(Modifier.fillMaxWidth().padding(bottom = margin), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 1400.dp).fillMaxWidth().padding(horizontal = if (inset) margin else 0.dp)) { content() }
    }
}

@Composable
private fun SpotifyShelf(
    shelf: SpotifyHomeShelf,
    isWide: Boolean,
    onOpen: (Screen) -> Unit,
) {
    val margin = if (isWide) 24.dp else 16.dp
    Column(Modifier.fillMaxWidth()) {
        val title =
            shelf.title ?: when (shelf.key) {
                SpotifyHomeShelf.NEW_RELEASES -> stringResource(Res.string.new_releases)
                SpotifyHomeShelf.MORE -> stringResource(Res.string.meld_spotify_more_for_you)
                SpotifyHomeShelf.LIKE_LISTENED -> stringResource(Res.string.meld_home_more_like, shelf.subject.orEmpty())
                SpotifyHomeShelf.NEW_FROM_LISTENED -> stringResource(Res.string.meld_home_new_from_listened)
                SpotifyHomeShelf.MIXES -> stringResource(Res.string.meld_home_mixes)
                SpotifyHomeShelf.FINISH_ALBUMS -> stringResource(Res.string.meld_home_finish_albums)
                else -> stringResource(Res.string.import_provider_spotify)
            }
        SectionTitle(
            title = title,
            modifier = Modifier.padding(horizontal = margin),
            // The row has the first new releases only; the others are a list of their own.
            onClick =
                if (shelf.key == SpotifyHomeShelf.NEW_RELEASES) {
                    { onOpen(SpotifyFolderScreen(SpotifyHomeShelf.NEW_RELEASES_LIST, title)) }
                } else {
                    null
                },
            isWide = isWide,
        )
        Spacer(Modifier.height(10.dp))
        val rowState = rememberLazyListState()
        DesktopHorizontalScrollControls(rowState) {
            LazyRow(state = rowState, contentPadding = PaddingValues(horizontal = margin)) {
                items(shelf.entries, key = SpotifyLibraryEntry::key, contentType = { "entry" }) { entry ->
                    Box(Modifier.width(if (isWide) 180.dp else 160.dp)) {
                        SpotifyLibraryCell(entry, isGridView = true) { onOpen(entry.screen()) }
                    }
                }
            }
        }
    }
}

/** How many rows of shortcuts are shown: Spotify's own home shows as many. */
private const val SHORTCUT_ROWS = 4

/** Spotify's first block as it shows it: a grid of small tiles, picture and name, instead of a row of large cards. */
@Composable
private fun SpotifyShortcuts(
    shelf: SpotifyHomeShelf,
    isWide: Boolean,
    onOpen: (Screen) -> Unit,
) {
    val margin = if (isWide) 24.dp else 16.dp
    val columns = if (isWide) 4 else 2
    Column(Modifier.fillMaxWidth()) {
        SectionTitle(
            title = shelf.title ?: stringResource(Res.string.import_provider_spotify),
            modifier = Modifier.padding(horizontal = margin),
            isWide = isWide,
        )
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().padding(horizontal = margin), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shelf.entries.take(columns * SHORTCUT_ROWS).chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { entry ->
                        Surface(
                            onClick = { onOpen(entry.screen()) },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.weight(1f).height(56.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                                    if (entry.imageUrl != null) {
                                        AsyncImage(url = entry.imageUrl, modifier = Modifier.size(56.dp))
                                    } else {
                                        Icon(entry.kind.icon, contentDescription = null)
                                    }
                                }
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp),
                                )
                            }
                        }
                    }
                    // A last row that is not full keeps the width of its tiles.
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
