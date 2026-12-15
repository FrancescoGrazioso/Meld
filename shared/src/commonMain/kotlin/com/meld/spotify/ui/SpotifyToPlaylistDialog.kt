@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.meld.spotify.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meld.spotify.library.HostAddToPlaylist
import com.meld.spotify.library.SpotifyToPlaylist
import com.meld.spotify.library.SpotifyToPlaylistState
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.add_to_playlist
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.continue_action
import com.metrolist.shared.generated.resources.meld_to_playlist_left_out
import com.metrolist.shared.generated.resources.meld_to_playlist_matching
import com.metrolist.shared.generated.resources.meld_to_playlist_none
import com.metrolist.shared.generated.resources.playlist_add_progress
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.ui.mobile.MobilePlaylistActions
import com.metrolist.shared.ui.mobile.rememberMobilePlaylistWorkflow
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform

/**
 * "Add to playlist" for a whole Spotify list, drawn once by the host of the app. While the tracks are looked
 * up on YouTube Music this shows how far that is; once they are, the songs go to the app's own "add to
 * playlist": the host's dialog where it gave one ([HostAddToPlaylist]), otherwise the one of the shared mobile
 * app, which is drawn here with a workflow of its own. Choosing the playlists, making a new one, the question
 * about songs already there and the saving are all upstream's.
 * The user is only stopped in between when some tracks have no song, to be told that they are left out.
 */
@Composable
internal fun SpotifyToPlaylistHost() {
    val koin = remember { KoinPlatform.getKoinOrNull() }
    val lists = remember { koin?.getOrNull<SpotifyToPlaylist>() } ?: return
    val database = remember { koin?.getOrNull<MusicDatabase>() } ?: return
    val scope = rememberCoroutineScope()
    // The host's own dialog where it has one to open, or the one of the shared mobile app, drawn here.
    val host = remember { koin?.getOrNull<HostAddToPlaylist>() }
    val workflow = if (host == null) rememberMobilePlaylistWorkflow(database, scope) else null
    val choosePlaylist: (List<SongItem>) -> Unit = { songs -> if (host != null) host.open(songs) else workflow?.select(songs) }
    val state by lists.state.collectAsState()
    val complete = state?.complete == true
    LaunchedEffect(complete) { if (complete) lists.take()?.let(choosePlaylist) }
    if (workflow != null) MobilePlaylistActions(workflow, database)

    val current = state?.takeUnless { it.complete } ?: return
    val songs = current.songs
    AlertDialog(
        onDismissRequest = lists::close,
        title = { Text(stringResource(Res.string.add_to_playlist)) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (current.title.isNotBlank()) {
                    Text(current.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                ToPlaylistProgress(current)
            }
        },
        confirmButton = {
            if (!songs.isNullOrEmpty()) {
                TextButton(onClick = { lists.take()?.let(choosePlaylist) }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.continue_action))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = lists::close, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(if (songs?.isEmpty() == true || current.error != null) Res.string.close else Res.string.cancel))
            }
        },
    )
}

@Composable
private fun ToPlaylistProgress(state: SpotifyToPlaylistState) {
    val songs = state.songs
    val error = state.error
    when {
        error != null -> {
            Text(stringResource(error.text()), color = MaterialTheme.colorScheme.error)
        }

        songs == null -> {
            Text(stringResource(Res.string.meld_to_playlist_matching))
            if (state.total > 0) {
                LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                Text(
                    stringResource(Res.string.playlist_add_progress, state.done, state.total),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }

        songs.isEmpty() -> {
            Text(stringResource(Res.string.meld_to_playlist_none))
        }

        else -> {
            Text(pluralStringResource(Res.plurals.meld_to_playlist_left_out, state.missing, state.missing))
        }
    }
}
