@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.meld.spotify.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyError
import com.meld.spotify.library.LibraryCells
import com.meld.spotify.library.SpotifyCollectionActions
import com.meld.spotify.library.SpotifyCollectionType
import com.meld.spotify.library.SpotifyInLibrary
import com.meld.spotify.library.SpotifyLibraryEntry
import com.meld.spotify.library.SpotifyLibraryEntryKind
import com.meld.spotify.library.libraryCells
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_download
import com.metrolist.shared.generated.resources.add_to_queue
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.play_next
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.generated.resources.import_provider_spotify
import com.metrolist.shared.generated.resources.meld_spotify_library_expired
import com.metrolist.shared.generated.resources.meld_spotify_liked_songs
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.ExpressiveFilterChip
import com.metrolist.shared.ui.components.GridCard
import com.metrolist.shared.ui.components.LibraryItemContainer
import com.metrolist.shared.ui.components.ListCard
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.navigation.SpotifySettingsScreen
import com.metrolist.shared.ui.screens.LibraryFilter
import com.metrolist.shared.ui.screens.LibrarySortType
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform

/**
 * Meld's part of the app's library screen: the Spotify filter chip, the Spotify rows among the
 * app's own, and what stands for them while they load or cannot. [None] leaves the screen as it is.
 */
@Stable
class LibraryExtras internal constructor(
    /** Only Spotify rows are wanted: the library shows none of its own items. */
    val spotifyOnly: Boolean = false,
    val chip: (@Composable () -> Unit)? = null,
    val status: (@Composable () -> Unit)? = null,
    private val entries: (query: String) -> List<SpotifyLibraryEntry> = { emptyList() },
    private val onOpen: (Screen) -> Unit = {},
) {
    /**
     * [items] as the library sorted them, with the Spotify rows that match [query] placed among them.
     * [playbackValues] are what the library sorted its items by, where the sort is by what was played.
     */
    @Composable
    fun cells(
        items: List<YTItem>,
        sort: LibrarySortType,
        direction: SortDirection,
        query: String,
        playbackValues: Map<String, Long> = emptyMap(),
    ): LibraryCells =
        remember(this, items, sort, direction, query, playbackValues) {
            libraryCells(items, entries(query), sort, direction == SortDirection.DESCENDING, playbackValues, status != null)
        }

    @Composable
    fun Row(
        cells: LibraryCells,
        cell: Int,
        isGridView: Boolean,
    ) {
        cells.entry(cell)?.let { SpotifyLibraryCell(it, isGridView) { onOpen(it.screen()) } }
    }

    companion object {
        val None = LibraryExtras()
    }
}

/**
 * The Spotify side of the library for the kind [filter] selects, or [LibraryExtras.None] while no
 * account is connected. The Spotify chip is a filter of its own next to the kind chips, so with
 * both selected the library shows only the Spotify items of that kind. An expired session keeps
 * the chip, so the way back in stays where the content was.
 *
 * [onOpen] opens a Spotify route; left out, the route is opened as [spotifyRouteOpener] says.
 */
@Composable
fun spotifyLibraryExtras(
    filter: LibraryFilter?,
    onFilterChange: (LibraryFilter?) -> Unit,
    onOpen: ((Screen) -> Unit)? = null,
): LibraryExtras {
    val library = remember { KoinPlatform.getKoin().getOrNull<SpotifyInLibrary>() } ?: return LibraryExtras.None
    val state by library.state.collectAsState()
    var stored by remember { mutableStateOf(Settings.shared.meldLibrarySpotifyOnly) }
    val setSpotifyOnly = { value: Boolean ->
        stored = value
        Settings.shared.meldLibrarySpotifyOnly = value
    }
    // Podcasts replace the whole library with a screen Spotify has no part in, so choosing them leaves the Spotify filter.
    LaunchedEffect(filter) { if (filter == LibraryFilter.PODCASTS) setSpotifyOnly(false) }
    if (!state.available) return LibraryExtras.None

    val spotifyOnly = stored && filter != LibraryFilter.PODCASTS
    val currentOnFilterChange by rememberUpdatedState(onFilterChange)
    // Read here and not as the parameter's default: a host without Meld's module has no way to open a route, and stops above.
    val currentOnOpen by rememberUpdatedState(onOpen ?: spotifyRouteOpener())
    val likedTitle = stringResource(Res.string.meld_spotify_liked_songs)
    // Off, the Library's own list is left to the app's items: Spotify's show only under the Spotify chip.
    val mixedIn = Settings.shared.meldSpotifyInLibrary
    return remember(library, state, filter, spotifyOnly, likedTitle, mixedIn) {
        val session = state.session
        val error = state.error(filter)
        val openSettings = { currentOnOpen(SpotifySettingsScreen) }
        LibraryExtras(
            spotifyOnly = spotifyOnly,
            chip = {
                SpotifyChip(spotifyOnly) {
                    if (filter == LibraryFilter.PODCASTS) currentOnFilterChange(null)
                    setSpotifyOnly(!spotifyOnly)
                }
            },
            status =
                when {
                    // Nothing of Spotify's is in the list, so neither is how its lists are doing.
                    !mixedIn && !spotifyOnly -> {
                        null
                    }

                    session is SpotifyConnectionState.Expired && spotifyOnly -> {
                        { SpotifySessionGate(session, PaddingValues(), openSettings) {} }
                    }

                    session is SpotifyConnectionState.Expired && filter != LibraryFilter.TRACKS -> {
                        { SpotifyExpiredRow(openSettings) }
                    }

                    error != null -> {
                        { SpotifyFailureRow(error, library::retry) }
                    }

                    state.loading(filter) -> {
                        { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    }

                    else -> {
                        null
                    }
                },
            entries = { query -> state.entries(filter, spotifyOnly, query, likedTitle, mixedIn) },
            onOpen = { currentOnOpen(it) },
        )
    }
}

@Composable
internal fun SpotifyChip(
    selected: Boolean,
    onClick: () -> Unit,
) {
    ExpressiveFilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(stringResource(Res.string.import_provider_spotify), style = MaterialTheme.typography.labelLarge, maxLines = 1) },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpotifyLibraryCell(
    entry: SpotifyLibraryEntry,
    isGridView: Boolean,
    onClick: () -> Unit,
) {
    val artistId = entry.id.takeIf { entry.kind == SpotifyLibraryEntryKind.ARTIST }
    val actions = remember { KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyCollectionActions>() }
    // A folder is not a list of tracks: it has no menu.
    val type = entry.collectionType().takeIf { actions != null && (actions.canPlay || actions.canDownload) }
    var menuOpen by remember { mutableStateOf(false) }
    val openMenu: (() -> Unit)? = if (type != null) ({ menuOpen = true }) else null
    LibraryItemContainer(
        isGridView = isGridView,
        onMenuClick = openMenu,
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = openMenu),
    ) {
        if (type != null && actions != null) {
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                val items =
                    listOfNotNull(
                        (Res.string.play to { actions.play(type, entry.id, entry.name) }).takeIf { actions.canPlay },
                        (Res.string.shuffle to { actions.play(type, entry.id, entry.name, shuffle = true) }).takeIf { actions.canPlay },
                        (Res.string.play_next to { actions.playNext(type, entry.id) }).takeIf { actions.canPlay },
                        (Res.string.add_to_queue to { actions.addToQueue(type, entry.id) }).takeIf { actions.canPlay },
                        (Res.string.action_download to { actions.download(type, entry.id) }).takeIf { actions.canDownload },
                    )
                items.forEach { (label, action) ->
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        onClick = {
                            menuOpen = false
                            action()
                        },
                    )
                }
            }
        }
        if (isGridView) {
            Box {
                GridCard(
                    title = entry.name,
                    subtitle = entry.subtitle(),
                    thumbnail = entry.imageUrl,
                    icon = entry.kind.icon,
                    artistId = artistId,
                )
                SpotifyBadge(Modifier.align(Alignment.TopEnd).padding(8.dp))
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ListCard(
                        title = entry.name,
                        subtitle = entry.subtitle(),
                        thumbnail = entry.imageUrl,
                        icon = entry.kind.icon,
                        artistId = artistId,
                    )
                }
                SpotifyBadge(Modifier.padding(horizontal = 8.dp))
            }
        }
    }
}

/** The kind of track list behind a library row; null for a folder. */
private fun SpotifyLibraryEntry.collectionType(): SpotifyCollectionType? =
    when (kind) {
        SpotifyLibraryEntryKind.LIKED -> SpotifyCollectionType.LIKED
        SpotifyLibraryEntryKind.PLAYLIST -> SpotifyCollectionType.PLAYLIST
        SpotifyLibraryEntryKind.ALBUM -> SpotifyCollectionType.ALBUM
        SpotifyLibraryEntryKind.ARTIST -> SpotifyCollectionType.ARTIST
        SpotifyLibraryEntryKind.MIX -> SpotifyCollectionType.MIX
        SpotifyLibraryEntryKind.FOLDER -> null
    }

/** Marks a row as coming from Spotify, the way the library badges its own special collections but quieter. */
@Composable
private fun SpotifyBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            stringResource(Res.string.import_provider_spotify),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
internal fun SpotifyExpiredRow(onClick: () -> Unit) {
    LibraryItemContainer(isGridView = false, onMenuClick = null, modifier = Modifier.clickable(onClick = onClick)) {
        ListCard(
            title = stringResource(Res.string.import_provider_spotify),
            subtitle = stringResource(Res.string.meld_spotify_library_expired),
            thumbnail = null,
            icon = MetrolistIcons.Outlined.Warning,
        )
    }
}

@Composable
internal fun SpotifyFailureRow(
    error: SpotifyError,
    onRetry: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(error.text()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.retry)) }
    }
}
