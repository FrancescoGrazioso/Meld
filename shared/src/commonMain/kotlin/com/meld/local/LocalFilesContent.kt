@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.meld.local

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.ui.text.style.TextOverflow
import com.metrolist.shared.generated.resources.albums
import com.metrolist.shared.generated.resources.artists
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.meld_local_videos
import com.metrolist.shared.generated.resources.meld_local_videos_include
import com.metrolist.shared.generated.resources.n_song
import com.metrolist.shared.generated.resources.songs
import com.metrolist.shared.ui.components.ListCard
import com.metrolist.shared.ui.navigation.NavigationBackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.artist
import com.metrolist.shared.generated.resources.meld_local_files_access
import com.metrolist.shared.generated.resources.meld_local_files_allow
import com.metrolist.shared.generated.resources.meld_local_files_count
import com.metrolist.shared.generated.resources.meld_local_files_empty
import com.metrolist.shared.generated.resources.meld_local_files_failed
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.search
import com.metrolist.shared.generated.resources.search_no_results
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.generated.resources.sort_by_create_date
import com.metrolist.shared.generated.resources.title
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.matchesSongQuery
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.components.ExpressiveFilterChip
import com.metrolist.shared.ui.components.GroupedListItem
import com.metrolist.shared.ui.components.SongListItem
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The device's song files as one list. [granted] says whether the platform lets Meld read them; while it
 * does not, the screen explains why access is asked and [onRequestAccess] asks for it. [onPlay] takes the
 * whole list, the row to start from and whether to shuffle. [onShowMenu] opens the platform's own menu for a
 * song, the same every other list of the app opens: a file is queued, liked and put in playlists like any song.
 * [onToggleVideos], where the platform has video files to offer, switches whether they are listed too, to play
 * their sound; [videos] says whether they are.
 */
@Composable
fun LocalFilesContent(
    store: LocalFilesStore,
    granted: Boolean,
    onRequestAccess: () -> Unit,
    onPlay: (songs: List<SongItem>, index: Int, shuffle: Boolean) -> Unit,
    onShowMenu: (SongItem) -> Unit,
    currentSongId: String?,
    isPlaying: Boolean,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    videos: Boolean = false,
    onToggleVideos: (() -> Unit)? = null,
) {
    val state by store.state.collectAsState()
    if (!granted) {
        return LocalFilesMessage(
            text = stringResource(Res.string.meld_local_files_access),
            action = stringResource(Res.string.meld_local_files_allow),
            onAction = onRequestAccess,
            contentPadding = contentPadding,
            modifier = modifier,
        )
    }
    when (val current = state) {
        LocalFilesState.Idle, LocalFilesState.Loading -> {
            Box(modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.Center) { ContainedLoadingIndicator() }
        }

        LocalFilesState.Failed -> {
            LocalFilesMessage(
                text = stringResource(Res.string.meld_local_files_failed),
                action = stringResource(Res.string.retry),
                onAction = store::refresh,
                contentPadding = contentPadding,
                modifier = modifier,
            )
        }

        is LocalFilesState.Loaded -> {
            if (current.songs.isEmpty()) {
                // Someone whose music is all videos has nothing to see until they are listed: the way there is offered here.
                val offerVideos = onToggleVideos?.takeUnless { videos }
                return LocalFilesMessage(
                    text = stringResource(Res.string.meld_local_files_empty),
                    action = offerVideos?.let { stringResource(Res.string.meld_local_videos_include) },
                    onAction = offerVideos ?: {},
                    contentPadding = contentPadding,
                    modifier = modifier,
                )
            }
            LocalFilesList(current.songs, onPlay, onShowMenu, currentSongId, isPlaying, contentPadding, modifier, videos, onToggleVideos)
        }
    }
}

/**
 * The files, as songs or gathered by album or by artist; an album or an artist opens the songs of it in the
 * same place, and going back closes it. What is played is what is shown: a search narrows the queue too, and
 * the order is the queue's.
 */
@Composable
private fun LocalFilesList(
    all: List<SongItem>,
    onPlay: (songs: List<SongItem>, index: Int, shuffle: Boolean) -> Unit,
    onShowMenu: (SongItem) -> Unit,
    currentSongId: String?,
    isPlaying: Boolean,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    videos: Boolean = false,
    onToggleVideos: (() -> Unit)? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(LocalFilesSort.ADDED) }
    var view by rememberSaveable { mutableStateOf(LocalFilesView.SONGS) }
    // The key of the album or artist whose songs are shown, among those of [view].
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val groups = remember(all, view) { all.groupedForLocalFiles(view) }
    // A group that is gone, its last file deleted, closes by itself.
    val group = groups.firstOrNull { it.key == opened }
    NavigationBackHandler(enabled = group != null) { opened = null }
    val term = query.trim()
    val songs =
        remember(all, group, term, sort) {
            (group?.songs ?: all).let { within -> if (term.isEmpty()) within else within.filter { it.matchesSongQuery(term) } }.sortedForLocalFiles(sort)
        }
    val shownGroups = remember(groups, term) { if (term.isEmpty()) groups else groups.filter { it.name.contains(term, ignoreCase = true) || it.detail?.contains(term, ignoreCase = true) == true } }
    val listsGroups = view != LocalFilesView.SONGS && group == null
    LazyColumn(modifier = modifier.fillMaxSize(), contentPadding = contentPadding) {
        item(key = "header", contentType = "header") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (group != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { opened = null }, shapes = IconButtonDefaults.shapes()) {
                            Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                        }
                        Column(Modifier.padding(start = 4.dp)) {
                            Text(group.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            group.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                Text(
                    text = pluralStringResource(Res.plurals.meld_local_files_count, songs.size, songs.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(Res.string.search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                if (group == null) {
                    // Four chips do not fit a narrow phone in every language: the row slides.
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            LocalFilesView.SONGS to Res.string.songs,
                            LocalFilesView.ALBUMS to Res.string.albums,
                            LocalFilesView.ARTISTS to Res.string.artists,
                        ).forEach { (option, label) ->
                            ExpressiveFilterChip(selected = view == option, onClick = { view = option }, label = { Text(stringResource(label)) })
                        }
                        // Not a way to look at the files but which files there are: the video files too, for their sound.
                        onToggleVideos?.let { toggle ->
                            ExpressiveFilterChip(selected = videos, onClick = toggle, label = { Text(stringResource(Res.string.meld_local_videos)) })
                        }
                    }
                }
                if (!listsGroups) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            LocalFilesSort.ADDED to Res.string.sort_by_create_date,
                            LocalFilesSort.TITLE to Res.string.title,
                            LocalFilesSort.ARTIST to Res.string.artist,
                        ).forEach { (option, label) ->
                            ExpressiveFilterChip(selected = sort == option, onClick = { sort = option }, label = { Text(stringResource(label)) })
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = { onPlay(songs, 0, false) },
                            enabled = songs.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Icon(MetrolistIcons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(Res.string.play))
                        }
                        FilledTonalButton(
                            onClick = { onPlay(songs, 0, true) },
                            enabled = songs.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Icon(MetrolistIcons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(Res.string.shuffle))
                        }
                    }
                }
            }
        }
        if (if (listsGroups) shownGroups.isEmpty() else songs.isEmpty()) {
            item(key = "no_results", contentType = "status") {
                Text(
                    text = stringResource(Res.string.search_no_results),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                )
            }
        }
        if (listsGroups) {
            itemsIndexed(shownGroups, key = { _, item -> item.key }, contentType = { _, _ -> "group" }) { index, item ->
                GroupedListItem(index = index, count = shownGroups.size, modifier = Modifier.padding(horizontal = 16.dp)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                // The search was for the album or the artist; inside, it would hide their songs.
                                query = ""
                                opened = item.key
                            }.padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        ListCard(
                            title = item.name,
                            subtitle =
                                listOfNotNull(item.detail, pluralStringResource(Res.plurals.n_song, item.songs.size, item.songs.size))
                                    .joinToString(" • "),
                            thumbnail = item.thumbnail,
                            icon = if (view == LocalFilesView.ARTISTS) MetrolistIcons.Outlined.Person else MetrolistIcons.Outlined.Album,
                        )
                    }
                }
            }
        } else {
            itemsIndexed(songs, key = { _, song -> song.id }, contentType = { _, _ -> "song" }) { index, song ->
                GroupedListItem(
                    index = index,
                    count = songs.size,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    isCurrent = song.id == currentSongId,
                ) {
                    SongListItem(
                        song = song,
                        onClick = { onPlay(songs, index, false) },
                        onShowMenu = { onShowMenu(song) },
                        onLongClick = { onShowMenu(song) },
                        isCurrent = song.id == currentSongId,
                        isPlaying = isPlaying && song.id == currentSongId,
                        clickableMetadata = false,
                        showThumbnail = true,
                        showAlbum = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalFilesMessage(
    text: String,
    action: String?,
    onAction: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().padding(contentPadding).padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(
                MetrolistIcons.Outlined.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            if (action != null) {
                Button(onClick = onAction, shapes = ButtonDefaults.shapes()) { Text(action) }
            }
        }
    }
}
