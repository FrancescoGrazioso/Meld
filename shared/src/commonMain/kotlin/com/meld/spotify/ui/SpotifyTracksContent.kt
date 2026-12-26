@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.meld.spotify.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meld.local.SpotifyPlaylistLocalSongs
import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyNotice
import com.meld.spotify.SpotifyNotices
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.SpotifyTrackItem
import com.meld.spotify.library.SpotifyCollectionType
import com.meld.spotify.library.SpotifyLibraryEntry
import com.meld.spotify.library.SpotifyPlaylistPicker
import com.meld.spotify.library.SpotifyToPlaylist
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.about
import com.metrolist.shared.generated.resources.add_to_playlist
import com.meld.spotify.library.SpotifyDownloadUi
import com.meld.spotify.library.SpotifyTrackOrder
import com.meld.spotify.library.SpotifyTrackSort
import com.meld.spotify.library.SpotifyTracksViewModel
import com.meld.spotify.library.arranged
import com.meld.spotify.library.isSpotifyArrangement
import com.meld.spotify.library.spotifyOrderOf
import com.meld.spotify.library.withSpotifyOrder
import com.meld.spotify.library.playableTrack
import com.meld.spotify.library.toEntry
import com.meld.spotify.library.toLibraryEntry
import com.meld.spotify.download.SpotifyKeptDownloads
import com.meld.spotify.download.keptKey
import com.meld.spotify.likes.SpotifyLikeSync
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.albums
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.delete
import com.metrolist.shared.generated.resources.delete_playlist
import com.metrolist.shared.generated.resources.delete_playlist_question
import com.metrolist.shared.generated.resources.description
import com.metrolist.shared.generated.resources.dismiss
import com.metrolist.shared.generated.resources.action_download
import com.metrolist.shared.generated.resources.add_to_queue
import com.metrolist.shared.generated.resources.album
import com.metrolist.shared.generated.resources.artist
import com.metrolist.shared.generated.resources.duration
import com.metrolist.shared.generated.resources.meld_local_in_playlist
import com.metrolist.shared.generated.resources.meld_local_in_playlist_description
import com.metrolist.shared.generated.resources.meld_spotify_appears_on
import com.metrolist.shared.generated.resources.meld_spotify_arrange_loading
import com.metrolist.shared.generated.resources.meld_spotify_add_to_playlist
import com.metrolist.shared.generated.resources.meld_spotify_compilations
import com.metrolist.shared.generated.resources.meld_spotify_featured_on
import com.metrolist.shared.generated.resources.meld_spotify_keep_downloaded
import com.metrolist.shared.generated.resources.meld_spotify_monthly_listeners
import com.metrolist.shared.generated.resources.meld_spotify_related_artists
import com.metrolist.shared.generated.resources.meld_spotify_singles
import com.metrolist.shared.generated.resources.meld_spotify_sort
import com.metrolist.shared.generated.resources.menu_copy_link
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.pin_to_speed_dial
import com.metrolist.shared.generated.resources.play_next
import com.metrolist.shared.generated.resources.playlist_direction_ascending
import com.metrolist.shared.generated.resources.playlist_direction_descending
import com.metrolist.shared.generated.resources.playlist_order_original
import com.metrolist.shared.generated.resources.playlists
import com.metrolist.shared.generated.resources.search
import com.metrolist.shared.generated.resources.unpin_from_speed_dial
import com.metrolist.shared.generated.resources.sort_by_create_date
import com.metrolist.shared.generated.resources.title
import com.metrolist.shared.generated.resources.add_to_library
import com.metrolist.shared.generated.resources.edit_playlist
import com.metrolist.shared.generated.resources.import_provider_spotify
import com.metrolist.shared.generated.resources.meld_spotify_download_not_found
import com.metrolist.shared.generated.resources.meld_spotify_download_nothing_new
import com.metrolist.shared.generated.resources.meld_spotify_download_preparing
import com.metrolist.shared.generated.resources.meld_spotify_download_queued
import com.metrolist.shared.generated.resources.meld_spotify_download_unreachable
import com.metrolist.shared.generated.resources.meld_spotify_edit_failed
import com.metrolist.shared.generated.resources.meld_spotify_n_not_on_youtube
import com.metrolist.shared.generated.resources.meld_spotify_empty_tracks
import com.metrolist.shared.generated.resources.meld_spotify_liked_songs
import com.metrolist.shared.generated.resources.meld_spotify_popular
import com.metrolist.shared.generated.resources.meld_spotify_preparing_shuffle
import com.metrolist.shared.generated.resources.meld_spotify_reorder_loading
import com.metrolist.shared.generated.resources.n_song
import com.metrolist.shared.generated.resources.ok
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.playlist_name
import com.metrolist.shared.generated.resources.playlist_reorder
import com.metrolist.shared.generated.resources.remove_from_library
import com.metrolist.shared.generated.resources.remove_from_playlist
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.ui.components.SongListItem
import com.metrolist.shared.ui.components.GroupedListItem
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.Artwork
import com.metrolist.shared.ui.components.CollectionHeader
import com.metrolist.shared.ui.components.CollectionHeaderHorizontalPadding
import com.metrolist.shared.ui.components.HeaderPlaybackButtons
import com.metrolist.shared.ui.components.RefreshIndicator
import com.metrolist.shared.ui.components.ReorderMenu
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.LazyListScrollbar
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.playback.listState
import com.metrolist.shared.ui.utils.setText
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.navigation.SpotifySettingsScreen
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.ui.utils.artistArtworkShape
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** How many rows before the end of the list the next page is asked for. */
private const val LOAD_AHEAD = 15

/**
 * A Spotify playlist, the liked songs, an album or an artist. [titleHint] is the name the
 * previous screen already knew, shown until the list has loaded.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpotifyTracksContent(
    viewModel: SpotifyTracksViewModel,
    type: SpotifyCollectionType,
    id: String,
    titleHint: String?,
    contentPadding: PaddingValues,
    onOpen: (Screen) -> Unit,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    val likeSync = remember { KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyLikeSync>() }
    val likedIds = likeSync?.likedIds?.collectAsState()
    SpotifySessionGate(state.session, contentPadding, { onOpen(SpotifySettingsScreen) }) {
        val info = state.info
        val tracks = state.tracks
        val likedTitle = stringResource(Res.string.meld_spotify_liked_songs)
        val title = info?.title ?: titleHint ?: likedTitle.takeIf { type == SpotifyCollectionType.LIKED }.orEmpty()
        val listState = rememberLazyListState()
        val picker = remember { KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyPlaylistPicker>() }
        val toPlaylist = remember { KoinPlatform.getKoinOrNull()?.takeIf { it.getOrNull<MusicDatabase>() != null }?.getOrNull<SpotifyToPlaylist>() }
        val speedDial = rememberSpotifySpeedDialToggle(type, id, state.info?.title ?: title.orEmpty(), state.info?.imageUrl)
        val keptDownloads = remember { KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyKeptDownloads>() }
        val keptKeys = keptDownloads?.keys?.collectAsState()
        val kept = keptKey(type, id) in keptKeys?.value.orEmpty()
        // Whenever the whole kept list is in, also after a refresh brought new tracks.
        LaunchedEffect(kept, state.tracks.complete, state.tracks.items.size) {
            if (kept && state.tracks.complete) keptDownloads?.opened(type, id)
        }
        val player = LocalPlaybackController.current
        // What the menu of a track does is the same wherever a Spotify track is shown.
        val menu = rememberSpotifyTrackMenu(viewModel.canPlay, onOpen)
        val nowPlaying by remember(player) { player.listState }.collectAsState(player.state.value.listState())
        var editingDetails by remember { mutableStateOf(false) }
        var confirmingDelete by remember { mutableStateOf(false) }
        LaunchedEffect(state.deleted) { if (state.deleted) onBack() }
        var reorderMode by rememberSaveable { mutableStateOf(false) }
        // Positions mean nothing to Spotify until the whole playlist is loaded, so that comes first.
        val reordering = reorderMode && state.canEdit && tracks.complete
        LaunchedEffect(reorderMode, state.canEdit, tracks.complete, tracks.error) {
            if (reorderMode && state.canEdit && !tracks.complete && tracks.error == null) viewModel.loadAll()
        }
        // The order while a row is being dragged. Spotify is told once, when the row is dropped; the list it then shows takes over.
        var dragged by remember { mutableStateOf<List<SpotifyTrackItem>?>(null) }
        var draggedUid by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(tracks.items) { dragged = null }
        var query by rememberSaveable { mutableStateOf("") }
        var searching by rememberSaveable { mutableStateOf(false) }
        val sortKey = "$type:$id"
        val storedOrders = Settings.shared.meldSpotifySorts
        val trackOrder = remember(storedOrders, sortKey) { spotifyOrderOf(storedOrders, sortKey) }
        var overflow by remember { mutableStateOf(false) }
        val clipboard = LocalClipboard.current
        val uiScope = rememberCoroutineScope()
        // Meld: the song files the user put in this playlist. They are kept here and Spotify knows nothing of them.
        val localSongs = remember { KoinPlatform.getKoinOrNull()?.getOrNull<SpotifyPlaylistLocalSongs>() }
        val localInPlaylist by remember(type, id) {
            localSongs?.takeIf { type == SpotifyCollectionType.PLAYLIST }?.songs(id) ?: flowOf(emptyList())
        }.collectAsState(emptyList())
        val copyLink = { link: String ->
            uiScope.launch {
                clipboard.setText(link)
                SpotifyNotices.show(SpotifyNotice.COPIED)
            }.let { }
        }
        var sortMenu by remember { mutableStateOf(false) }
        val plain = isSpotifyArrangement(query, trackOrder)
        // A search or another order is over the whole list, so the rest of it is loaded; reordering needs Spotify's order.
        LaunchedEffect(plain, tracks.complete, tracks.error) {
            if (!plain) {
                reorderMode = false
                if (!tracks.complete && tracks.error == null) viewModel.loadAll()
            }
        }
        val items = remember(dragged, tracks.items, query, trackOrder) { (dragged ?: tracks.items).arranged(query, trackOrder) }
        val keys = remember(items) { items.rowKeys() }

        fun moveBefore(
            item: SpotifyTrackItem,
            before: SpotifyTrackItem?,
        ) {
            val uid = item.uid
            // An entry without a uid cannot be named to Spotify, neither as what moves nor as where to.
            if (uid == null || (before != null && before.uid == null) || !viewModel.move(uid, before?.uid)) dragged = null
        }
        val reorderState =
            rememberReorderableLazyListState(listState) { from, to ->
                val fromIndex = keys.indexOf(from.key)
                val toIndex = keys.indexOf(to.key)
                if (fromIndex >= 0 && toIndex >= 0) dragged = items.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
            }
        LaunchedEffect(reorderState.isAnyItemDragging) {
            val uid = draggedUid
            if (reorderState.isAnyItemDragging || uid == null) return@LaunchedEffect
            draggedUid = null
            val order = dragged ?: return@LaunchedEffect
            val position = order.indexOfFirst { it.uid == uid }
            if (position < 0 || order == tracks.items) dragged = null else moveBefore(order[position], order.getOrNull(position + 1))
        }
        // Restarted after every page so that a list still near its end asks for the next one; a failed page waits for Retry.
        LaunchedEffect(listState, tracks.items.size, tracks.complete, tracks.error) {
            if (tracks.items.isEmpty() || tracks.complete || tracks.error != null) return@LaunchedEffect
            snapshotFlow {
                val layout = listState.layoutInfo
                (layout.visibleItemsInfo.lastOrNull()?.index ?: 0) >= layout.totalItemsCount - LOAD_AHEAD
            }.first { it }
            viewModel.loadMore()
        }
        val refreshState = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = tracks.refreshing,
            onRefresh = viewModel::refresh,
            state = refreshState,
            indicator = {
                RefreshIndicator(
                    state = refreshState,
                    isRefreshing = tracks.refreshing,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = contentPadding.calculateTopPadding()),
                )
            },
            modifier = modifier.fillMaxSize(),
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val isMedium = maxWidth >= 600.dp
                val itemModifier = Modifier.widthIn(max = 1400.dp).fillMaxWidth()
                val canPlay = viewModel.canPlay
                DragScrollableColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = contentPadding,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    item(key = "header") {
                        CollectionHeader(
                            isWide = false,
                            isMedium = isMedium,
                            modifier = itemModifier,
                            artwork = { artworkModifier, cornerRadius ->
                                Artwork(
                                    thumbnail = info?.imageUrl,
                                    icon = type.icon,
                                    modifier = artworkModifier,
                                    iconSize = 72.dp,
                                    cornerRadius = cornerRadius,
                                    shape =
                                        if (type == SpotifyCollectionType.ARTIST) {
                                            artistArtworkShape(id)
                                        } else {
                                            RoundedCornerShape(cornerRadius)
                                        },
                                )
                            },
                            actions =
                                if (canPlay && tracks.items.any { it.playableTrack != null }) {
                                    {
                                        HeaderPlaybackButtons(
                                            onPlayAll = { if (trackOrder.isSpotifys) viewModel.play(title = title) else viewModel.playInOrder(trackOrder, title) },
                                            onShuffle = { viewModel.shuffle(title) },
                                            playLabel = stringResource(Res.string.play),
                                            shuffleLabel = stringResource(Res.string.shuffle),
                                            buttonHeight = 40.dp,
                                            modifier = Modifier.fillMaxWidth(),
                                            enabled = !state.preparingShuffle,
                                        )
                                    }
                                } else {
                                    null
                                },
                        ) {
                            Text(title, style = MaterialTheme.typography.headlineMediumEmphasized)
                            val count = (info?.trackCount ?: tracks.total).takeIf { type != SpotifyCollectionType.ARTIST }
                            Text(
                                text =
                                    listOfNotNull(
                                        stringResource(Res.string.import_provider_spotify),
                                        info?.owner,
                                        count?.let { pluralStringResource(Res.plurals.n_song, it, it) },
                                    ).joinToString(" • "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            info?.description?.takeIf { it.isNotBlank() }?.let { description ->
                                Text(
                                    text = description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                            val missing = tracks.items.count { it.track?.id in state.marks.notFound }
                            if (missing > 0) {
                                Text(
                                    text = pluralStringResource(Res.plurals.meld_spotify_n_not_on_youtube, missing, missing),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            state.download?.let { download ->
                                Text(
                                    text = downloadText(download),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            if (state.preparingShuffle) {
                                Text(
                                    text = stringResource(Res.string.meld_spotify_preparing_shuffle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            val canDownloadAll = viewModel.canDownload && tracks.items.any { it.playableTrack != null }
                            val following = state.following
                            val canArrange = type != SpotifyCollectionType.ARTIST && tracks.items.size > 1
                            run {
                                Row {
                                    if (canArrange) {
                                        IconToggleButton(
                                            checked = searching,
                                            onCheckedChange = {
                                                searching = it
                                                if (!it) query = ""
                                            },
                                        ) {
                                            Icon(MetrolistIcons.Outlined.Search, contentDescription = stringResource(Res.string.search))
                                        }
                                        Box {
                                            IconToggleButton(checked = !trackOrder.isSpotifys, onCheckedChange = { sortMenu = true }) {
                                                Icon(
                                                    MetrolistIcons.Outlined.Tune,
                                                    contentDescription = stringResource(Res.string.meld_spotify_sort),
                                                )
                                            }
                                            SortMenu(expanded = sortMenu, order = trackOrder, onDismiss = { sortMenu = false }) {
                                                sortMenu = false
                                                Settings.shared.meldSpotifySorts = withSpotifyOrder(Settings.shared.meldSpotifySorts, sortKey, it)
                                            }
                                        }
                                    }
                                    if (following != null) {
                                        IconToggleButton(checked = following, onCheckedChange = { viewModel.toggleFollow() }) {
                                            Icon(
                                                // The pair upstream's own menus use for "in the library" and "add to it".
                                                if (following) MetrolistIcons.Outlined.LibraryMusic else MetrolistIcons.Outlined.LibraryAdd,
                                                contentDescription =
                                                    stringResource(if (following) Res.string.remove_from_library else Res.string.add_to_library),
                                            )
                                        }
                                    }
                                    if (canDownloadAll) {
                                        IconButton(
                                            onClick = viewModel::downloadAll,
                                            enabled = state.download.let { it == null || it.result != null },
                                            shapes = IconButtonDefaults.shapes(),
                                        ) {
                                            Icon(MetrolistIcons.Outlined.Download, contentDescription = stringResource(Res.string.action_download))
                                        }
                                    }
                                    if (state.canEditDetails) {
                                        IconButton(onClick = { editingDetails = true }, shapes = IconButtonDefaults.shapes()) {
                                            Icon(
                                                MetrolistIcons.Outlined.Edit,
                                                contentDescription = stringResource(Res.string.edit_playlist),
                                            )
                                        }
                                    }
                                    if (state.canDelete) {
                                        IconButton(
                                            onClick = { confirmingDelete = true },
                                            enabled = !state.deleting,
                                            shapes = IconButtonDefaults.shapes(),
                                        ) {
                                            Icon(
                                                MetrolistIcons.Outlined.Delete,
                                                contentDescription = stringResource(Res.string.delete_playlist),
                                            )
                                        }
                                    }
                                    if (state.canEdit && plain) {
                                        IconToggleButton(checked = reorderMode, onCheckedChange = { reorderMode = it }) {
                                            Icon(
                                                MetrolistIcons.Outlined.DragIndicator,
                                                contentDescription = stringResource(Res.string.playlist_reorder),
                                            )
                                        }
                                    }
                                    Box {
                                        IconButton(onClick = { overflow = true }, shapes = IconButtonDefaults.shapes()) {
                                            Icon(MetrolistIcons.Default.MoreVert, contentDescription = stringResource(Res.string.more_options))
                                        }
                                        DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                                            if (canPlay && tracks.items.any { it.playableTrack != null }) {
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(Res.string.play_next)) },
                                                    onClick = {
                                                        overflow = false
                                                        viewModel.queueAll(next = true)
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(Res.string.add_to_queue)) },
                                                    onClick = {
                                                        overflow = false
                                                        viewModel.queueAll(next = false)
                                                    },
                                                )
                                            }
                                            // To one of the app's own playlists, which hold YouTube songs: every track is matched first.
                                            if (toPlaylist != null && tracks.items.any { it.playableTrack != null }) {
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(Res.string.add_to_playlist)) },
                                                    onClick = {
                                                        overflow = false
                                                        toPlaylist.open(title) { viewModel.allTracks() }
                                                    },
                                                )
                                            }
                                            if (picker != null && tracks.items.any { it.playableTrack != null }) {
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(Res.string.meld_spotify_add_to_playlist)) },
                                                    onClick = {
                                                        overflow = false
                                                        picker.openAll(info?.title.orEmpty()) { viewModel.allTracks() }
                                                    },
                                                )
                                            }
                                            if (keptDownloads != null && type != SpotifyCollectionType.ARTIST) {
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(Res.string.meld_spotify_keep_downloaded)) },
                                                    trailingIcon = {
                                                        if (kept) Icon(MetrolistIcons.Filled.Check, contentDescription = null)
                                                    },
                                                    onClick = {
                                                        overflow = false
                                                        keptDownloads.set(type, id, !kept)
                                                    },
                                                )
                                            }
                                            if (speedDial != null && state.info != null) {
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            stringResource(
                                                                if (speedDial.isPinned) Res.string.unpin_from_speed_dial else Res.string.pin_to_speed_dial,
                                                            ),
                                                        )
                                                    },
                                                    onClick = {
                                                        overflow = false
                                                        speedDial.toggle()
                                                    },
                                                )
                                            }
                                            spotifyLink(type, id)?.let { link ->
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(Res.string.menu_copy_link)) },
                                                    onClick = {
                                                        overflow = false
                                                        copyLink(link)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                if (searching) {
                                    OutlinedTextField(
                                        value = query,
                                        onValueChange = { query = it },
                                        placeholder = { Text(stringResource(Res.string.search)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    )
                                }
                                if (!plain && !tracks.complete && tracks.error == null) {
                                    Text(
                                        text = stringResource(Res.string.meld_spotify_arrange_loading),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                                if (reorderMode && !tracks.complete && tracks.error == null) {
                                    Text(
                                        text = stringResource(Res.string.meld_spotify_reorder_loading),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    if (type == SpotifyCollectionType.ARTIST && tracks.items.isNotEmpty()) {
                        item(key = "popular") { SectionTitle(stringResource(Res.string.meld_spotify_popular), itemModifier) }
                    }
                    itemsIndexed(items, key = { index, _ -> keys[index] }, contentType = { _, _ -> "track" }) { index, item ->
                        val row: @Composable (leading: (@Composable () -> Unit)?) -> Unit = { leading ->
                            SpotifyTrackRow(
                                item = item,
                                index = index,
                                count = items.size,
                                numbered = type == SpotifyCollectionType.ALBUM,
                                onClick =
                                    when {
                                        !canPlay -> null
                                        plain -> ({ viewModel.play(index, title) })
                                        else -> ({ viewModel.play(items, item, title) })
                                    },
                                onPlayNext = if (canPlay) viewModel::playNext else null,
                                onAddToQueue = if (canPlay) viewModel::addToQueue else null,
                                liked = item.track?.id in likedIds?.value.orEmpty(),
                                playing = item.track?.id?.let { state.marks.youtubeIds[it] }.let { it != null && it == nowPlaying.currentSongId },
                                downloaded = item.track?.id?.let(state.marks::isDownloaded) == true,
                                notOnYouTube = item.track?.id in state.marks.notFound,
                                modifier = itemModifier.padding(horizontal = CollectionHeaderHorizontalPadding),
                                onAddToPlaylist = picker?.let { { track: SpotifyTrack -> it.open(track) } },
                                onDownload = if (viewModel.canDownload) viewModel::download else null,
                                onChooseVersion = menu.chooseVersion,
                                onToggleLike =
                                    menu.setLiked?.let { setLiked ->
                                        { track: SpotifyTrack -> setLiked(track, track.id !in likedIds?.value.orEmpty()) }
                                    },
                                onCopyLink = menu.copyLink,
                                onStartRadio = menu.startRadio,
                                // Not from inside that same album or artist.
                                onOpenAlbum = menu.openAlbum.takeIf { type != SpotifyCollectionType.ALBUM },
                                onOpenArtist = menu.openArtist.takeIf { type != SpotifyCollectionType.ARTIST },
                                onRemove = if (state.canEdit && item.uid != null) ({ viewModel.remove(item) }) else null,
                                leading = leading,
                            )
                        }
                        val uid = item.uid
                        // A row keyed by position has no uid of its own to move by.
                        if (reordering && uid != null && keys[index] is String) {
                            ReorderableItem(reorderState, key = keys[index]) {
                                val handle = Modifier.draggableHandle(onDragStarted = { _ -> draggedUid = uid })
                                val up = index > 0
                                val down = index < items.lastIndex
                                row {
                                    ReorderMenu(
                                        onMoveUp = if (up) ({ moveBefore(item, items[index - 1]) }) else null,
                                        onMoveDown = if (down) ({ moveBefore(item, items.getOrNull(index + 2)) }) else null,
                                        dragHandleModifier = handle,
                                        onMoveToTop = if (up) ({ moveBefore(item, items.first()) }) else null,
                                        onMoveToBottom = if (down) ({ moveBefore(item, null) }) else null,
                                    )
                                }
                            }
                        } else {
                            row(null)
                        }
                    }
                    item(key = "status") {
                        SpotifyListStatus(
                            state = tracks,
                            shown = tracks.items.size,
                            empty = stringResource(Res.string.meld_spotify_empty_tracks),
                            onRetry = viewModel::loadMore,
                            modifier = itemModifier,
                        )
                    }
                    if (localInPlaylist.isNotEmpty()) {
                        item(key = "local_songs") {
                            Column(itemModifier) {
                                SectionTitle(stringResource(Res.string.meld_local_in_playlist), Modifier)
                                Text(
                                    text = stringResource(Res.string.meld_local_in_playlist_description),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = CollectionHeaderHorizontalPadding).padding(bottom = 8.dp),
                                )
                            }
                        }
                        itemsIndexed(localInPlaylist, key = { _, song -> "local:${song.id}" }, contentType = { _, _ -> "local" }) { index, song ->
                            var menuOpen by remember(song.id) { mutableStateOf(false) }
                            GroupedListItem(
                                index = index,
                                count = localInPlaylist.size,
                                modifier = itemModifier.padding(horizontal = CollectionHeaderHorizontalPadding),
                                isCurrent = song.id == nowPlaying.currentSongId,
                            ) {
                                Box {
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(Res.string.remove_from_playlist)) },
                                            onClick = {
                                                menuOpen = false
                                                uiScope.launch { localSongs?.remove(id, song.id) }
                                            },
                                        )
                                    }
                                }
                                SongListItem(
                                    song = song,
                                    onClick = { player.playQueue(localInPlaylist, index, title) },
                                    onShowMenu = { menuOpen = true },
                                    onLongClick = { menuOpen = true },
                                    isCurrent = song.id == nowPlaying.currentSongId,
                                    clickableMetadata = false,
                                    showThumbnail = true,
                                    showAlbum = true,
                                )
                            }
                        }
                    }
                    // An artist's page, in the order Spotify shows it: the artist's own releases, the playlists, the
                    // albums of others, similar artists, and last what the artist says about themselves.
                    info?.let { page ->
                        entrySection("albums", Res.string.albums, page.albums.map { it.toLibraryEntry() }, MetrolistIcons.Outlined.Album, itemModifier, onOpen)
                        entrySection("singles", Res.string.meld_spotify_singles, page.singles.map { it.toLibraryEntry() }, MetrolistIcons.Outlined.Album, itemModifier, onOpen)
                        entrySection(
                            "compilations",
                            Res.string.meld_spotify_compilations,
                            page.compilations.map { it.toLibraryEntry() },
                            MetrolistIcons.Outlined.Album,
                            itemModifier,
                            onOpen,
                        )
                        entrySection(
                            "playlists",
                            Res.string.playlists,
                            page.playlists.map { it.toEntry() },
                            MetrolistIcons.AutoMirrored.Outlined.QueueMusic,
                            itemModifier,
                            onOpen,
                        )
                        entrySection(
                            "featured",
                            Res.string.meld_spotify_featured_on,
                            page.featuredOn.map { it.toEntry() },
                            MetrolistIcons.AutoMirrored.Outlined.QueueMusic,
                            itemModifier,
                            onOpen,
                        )
                        // Albums of other artists: the row names them, where an own release names its year.
                        entrySection("appears", Res.string.meld_spotify_appears_on, page.appearsOn.map { it.toEntry() }, MetrolistIcons.Outlined.Album, itemModifier, onOpen)
                        entrySection(
                            "related",
                            Res.string.meld_spotify_related_artists,
                            page.relatedArtists.map { it.toEntry() },
                            MetrolistIcons.Outlined.Person,
                            itemModifier,
                            onOpen,
                        )
                        val about = page.about?.takeIf { it.isNotBlank() }
                        if (about != null || page.monthlyListeners != null) {
                            item(key = "about") {
                                Column(itemModifier) {
                                    SectionTitle(stringResource(Res.string.about), Modifier)
                                    ArtistAbout(about, page.monthlyListeners)
                                }
                            }
                        }
                    }
                    item(key = "end") { Spacer(Modifier.height(32.dp)) }
                }
                // The bar upstream's own lists have at their side: a long playlist is crossed by dragging it.
                LazyListScrollbar(
                    state = listState,
                    modifier =
                        Modifier
                            .align(Alignment.CenterEnd)
                            .padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()),
                )
                state.editFailure?.let { error ->
                    Snackbar(
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = contentPadding.calculateBottomPadding())
                                .padding(16.dp)
                                .widthIn(max = 600.dp),
                        // Asking again for what Spotify does not allow would only fail again.
                        action =
                            if (error is SpotifyError.Forbidden) {
                                null
                            } else {
                                { TextButton(onClick = viewModel::retryEdit) { Text(stringResource(Res.string.retry)) } }
                            },
                        dismissAction = {
                            IconButton(onClick = viewModel::dismissEditFailure, shapes = IconButtonDefaults.shapes()) {
                                Icon(MetrolistIcons.Outlined.Close, contentDescription = stringResource(Res.string.dismiss))
                            }
                        },
                    ) {
                        Text(stringResource(Res.string.meld_spotify_edit_failed, stringResource(error.text())))
                    }
                }
            }
        }
        if (confirmingDelete) {
            AlertDialog(
                onDismissRequest = { confirmingDelete = false },
                title = { Text(stringResource(Res.string.delete_playlist_question)) },
                text = { Text(title) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.delete()
                            confirmingDelete = false
                        },
                    ) { Text(stringResource(Res.string.delete)) }
                },
                dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text(stringResource(Res.string.cancel)) } },
            )
        }
        state.followFailure?.let { error ->
            AlertDialog(
                onDismissRequest = viewModel::dismissFollowFailure,
                title = { Text(title) },
                text = { Text(stringResource(Res.string.meld_spotify_edit_failed, stringResource(error.text()))) },
                confirmButton = { TextButton(onClick = viewModel::dismissFollowFailure) { Text(stringResource(Res.string.ok)) } },
            )
        }
        state.deleteFailure?.let { error ->
            AlertDialog(
                onDismissRequest = viewModel::dismissDeleteFailure,
                title = { Text(stringResource(Res.string.delete_playlist)) },
                text = { Text(stringResource(Res.string.meld_spotify_edit_failed, stringResource(error.text()))) },
                confirmButton = { TextButton(onClick = viewModel::dismissDeleteFailure) { Text(stringResource(Res.string.ok)) } },
            )
        }
        if (editingDetails && info != null) {
            var name by remember { mutableStateOf(info.title) }
            var description by remember { mutableStateOf(info.description.orEmpty()) }
            AlertDialog(
                onDismissRequest = { editingDetails = false },
                title = { Text(stringResource(Res.string.edit_playlist)) },
                text = {
                    Column {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text(stringResource(Res.string.playlist_name)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            label = { Text(stringResource(Res.string.description)) },
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = name.isNotBlank(),
                        onClick = {
                            viewModel.editDetails(name, description)
                            editingDetails = false
                        },
                    ) { Text(stringResource(Res.string.save)) }
                },
                dismissButton = { TextButton(onClick = { editingDetails = false }) { Text(stringResource(Res.string.cancel)) } },
            )
        }
    }
}

/** The page of a list on open.spotify.com; the liked songs have none worth sharing. */
private fun spotifyLink(
    type: SpotifyCollectionType,
    id: String,
): String? =
    when (type) {
        SpotifyCollectionType.PLAYLIST -> "https://open.spotify.com/playlist/$id"
        SpotifyCollectionType.ALBUM -> "https://open.spotify.com/album/$id"
        SpotifyCollectionType.ARTIST -> "https://open.spotify.com/artist/$id"
        else -> null
    }

/** What to order the list by, and under it which way. Another thing to order by starts the way that is usual for it. */
@Composable
private fun SortMenu(
    expanded: Boolean,
    order: SpotifyTrackOrder,
    onDismiss: () -> Unit,
    onOrder: (SpotifyTrackOrder) -> Unit,
) {
    @Composable
    fun choice(
        label: String,
        chosen: Boolean,
        choose: SpotifyTrackOrder,
    ) = DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { if (chosen) Icon(MetrolistIcons.Filled.Check, contentDescription = null) },
        onClick = { onOrder(if (chosen) order else choose) },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        SpotifyTrackSort.entries.forEach { choice(stringResource(it.label()), it == order.sort, SpotifyTrackOrder(it)) }
        HorizontalDivider()
        choice(stringResource(Res.string.playlist_direction_ascending), !order.descending, order.copy(descending = false))
        choice(stringResource(Res.string.playlist_direction_descending), order.descending, order.copy(descending = true))
    }
}

/** The name of a way to order the list. */
private fun SpotifyTrackSort.label() =
    when (this) {
        SpotifyTrackSort.SPOTIFY -> Res.string.playlist_order_original
        SpotifyTrackSort.TITLE -> Res.string.title
        SpotifyTrackSort.ARTIST -> Res.string.artist
        SpotifyTrackSort.ALBUM -> Res.string.album
        SpotifyTrackSort.DURATION -> Res.string.duration
        SpotifyTrackSort.DATE_ADDED -> Res.string.sort_by_create_date
    }

/** What the header says about a download: the lookup while it runs, then what was queued and what was left out. */
@Composable
private fun downloadText(download: SpotifyDownloadUi): String {
    val result = download.result ?: return stringResource(Res.string.meld_spotify_download_preparing, download.done, download.total)
    val parts =
        listOfNotNull(
            when {
                result.queued > 0 -> pluralStringResource(Res.plurals.meld_spotify_download_queued, result.queued, result.queued)
                result.found > 0 -> stringResource(Res.string.meld_spotify_download_nothing_new)
                else -> null
            },
            result.notFound.takeIf { it > 0 }?.let { stringResource(Res.string.meld_spotify_download_not_found, it) },
            result.unreachable.takeIf { it > 0 }?.let { stringResource(Res.string.meld_spotify_download_unreachable, it) },
        )
    return parts.joinToString(" • ").ifEmpty { stringResource(Res.string.meld_spotify_download_not_found, 0) }
}

/**
 * The list keys: an entry's uid, which follows it when the playlist is reordered. An entry without one, or
 * one Spotify repeated across pages, is keyed by position, so that no key is used twice.
 */
internal fun List<SpotifyTrackItem>.rowKeys(): List<Any> {
    val seen = HashSet<String>()
    return mapIndexed { index, item -> item.uid?.takeIf(seen::add) ?: index }
}

/** One shelf of an artist's page: its title and its rows. An empty shelf is not shown at all. */
private fun LazyListScope.entrySection(
    key: String,
    title: StringResource,
    entries: List<SpotifyLibraryEntry>,
    icon: ImageVector,
    modifier: Modifier,
    onOpen: (Screen) -> Unit,
) {
    if (entries.isEmpty()) return
    item(key = key) { SectionTitle(stringResource(title), modifier) }
    items(entries, key = { "$key:${it.id}" }, contentType = { key }) { entry ->
        SpotifyLibraryRow(
            title = entry.name,
            subtitle = entry.subtitle(),
            imageUrl = entry.imageUrl,
            icon = icon,
            onClick = { onOpen(entry.screen()) },
            modifier = modifier,
        )
    }
}

/**
 * What the artist says about themselves, and how many people listen to them. A biography can run to pages, so
 * it opens with its first lines and a tap shows the rest.
 */
@Composable
private fun ArtistAbout(
    text: String?,
    monthlyListeners: Long?,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = CollectionHeaderHorizontalPadding).padding(bottom = 12.dp)) {
        monthlyListeners?.let { listeners ->
            Text(
                text = stringResource(Res.string.meld_spotify_monthly_listeners, listeners.grouped()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        text?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (open) Int.MAX_VALUE else ABOUT_CLOSED_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp).clickable { open = !open },
            )
        }
    }
}

/** 12345678 as "12 345 678": the digits in threes, with the thin space no language reads as a decimal mark. */
internal fun Long.grouped(): String =
    toString()
        .reversed()
        .chunked(3)
        .joinToString("\u202F")
        .reversed()

private const val ABOUT_CLOSED_LINES = 4

@Composable
private fun SectionTitle(
    text: String,
    modifier: Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLargeEmphasized,
        modifier = modifier.padding(horizontal = CollectionHeaderHorizontalPadding, vertical = 12.dp),
    )
}

private val SpotifyCollectionType.icon
    get() =
        when (this) {
            SpotifyCollectionType.LIKED -> MetrolistIcons.Default.Favorite
            SpotifyCollectionType.PLAYLIST -> MetrolistIcons.AutoMirrored.Outlined.QueueMusic
            SpotifyCollectionType.ALBUM -> MetrolistIcons.Outlined.Album
            SpotifyCollectionType.ARTIST -> MetrolistIcons.Outlined.Person
            SpotifyCollectionType.MIX -> MetrolistIcons.AutoMirrored.Outlined.QueueMusic
        }
