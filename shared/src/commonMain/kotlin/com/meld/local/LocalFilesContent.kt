@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.meld.local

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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.metrolist.shared.generated.resources.add_to_queue
import com.metrolist.shared.generated.resources.artist
import com.metrolist.shared.generated.resources.play_next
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
 * whole list, the row to start from and whether to shuffle. The menu of a row holds what makes sense for a
 * file: the queue. Liking, playlists and downloads belong to songs the library keeps, which these are not.
 */
@Composable
fun LocalFilesContent(
    store: LocalFilesStore,
    granted: Boolean,
    onRequestAccess: () -> Unit,
    onPlay: (songs: List<SongItem>, index: Int, shuffle: Boolean) -> Unit,
    onPlayNext: (SongItem) -> Unit,
    onAddToQueue: (SongItem) -> Unit,
    currentSongId: String?,
    isPlaying: Boolean,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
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
            val all = current.songs
            var query by rememberSaveable { mutableStateOf("") }
            var sort by rememberSaveable { mutableStateOf(LocalFilesSort.ADDED) }
            // What is played is what is shown: a search narrows the queue too, and the order is the queue's.
            val songs =
                remember(all, query, sort) {
                    val term = query.trim()
                    (if (term.isEmpty()) all else all.filter { it.matchesSongQuery(term) }).sortedForLocalFiles(sort)
                }
            if (all.isEmpty()) {
                return LocalFilesMessage(
                    text = stringResource(Res.string.meld_local_files_empty),
                    action = null,
                    onAction = {},
                    contentPadding = contentPadding,
                    modifier = modifier,
                )
            }
            LazyColumn(modifier = modifier.fillMaxSize(), contentPadding = contentPadding) {
                item(key = "header", contentType = "header") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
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
                if (songs.isEmpty()) {
                    item(key = "no_results", contentType = "status") {
                        Text(
                            text = stringResource(Res.string.search_no_results),
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                        )
                    }
                }
                itemsIndexed(songs, key = { _, song -> song.id }, contentType = { _, _ -> "song" }) { index, song ->
                    GroupedListItem(
                        index = index,
                        count = songs.size,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        isCurrent = song.id == currentSongId,
                    ) {
                        var menuOpen by remember(song.id) { mutableStateOf(false) }
                        Box {
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                listOf(Res.string.play_next to onPlayNext, Res.string.add_to_queue to onAddToQueue).forEach { (label, action) ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(label)) },
                                        onClick = {
                                            menuOpen = false
                                            action(song)
                                        },
                                    )
                                }
                            }
                        }
                        SongListItem(
                            song = song,
                            onClick = { onPlay(songs, index, false) },
                            onShowMenu = { menuOpen = true },
                            onLongClick = { menuOpen = true },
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
