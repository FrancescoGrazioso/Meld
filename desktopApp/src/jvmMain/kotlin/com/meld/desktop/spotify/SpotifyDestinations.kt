@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.meld.desktop.spotify

import com.metrolist.shared.settings.Settings
import org.koin.mp.KoinPlatform
import com.metrolist.shared.ui.navigation.LocalFilesScreen
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.generated.resources.meld_local_files
import com.metrolist.desktop.ui.components.SongContextMenu
import com.metrolist.desktop.state.playback.PlayerState
import com.meld.local.LocalFilesStore
import com.meld.local.LocalFilesContent
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.meld.spotify.ui.SpotifyScreen
import com.metrolist.desktop.state.app.UiState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.refresh
import com.metrolist.shared.ui.components.CollectionHeaderNavigation
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.LocalNavigator
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.navigation.SpotifyFolderScreen
import com.metrolist.shared.ui.navigation.SpotifySettingsScreen
import com.metrolist.shared.ui.navigation.SpotifyTracksScreen
import org.jetbrains.compose.resources.stringResource

/** Draws [destination] when it is one of Meld's Spotify routes and says whether it was. */
@Composable
fun spotifyDestination(destination: Screen): Boolean {
    val navigator = LocalNavigator.current
    when (destination) {
        is SpotifyFolderScreen, is SpotifyTracksScreen -> {
            SpotifyScreen(destination, navigator::navigate, { navigator.goBack() }) { title, onRefresh, content ->
                // A track list has its own header with the title.
                SpotifyScreenHost(title.takeIf { destination is SpotifyFolderScreen }, onRefresh) {
                    content(PaddingValues(bottom = 16.dp))
                }
            }
        }

        LocalFilesScreen -> {
            LocalFilesDestination()
        }

        // Desktop settings are an overlay, not a route: open it over the screen that asked.
        SpotifySettingsScreen -> {
            LaunchedEffect(Unit) {
                navigator.goBack()
                UiState.showIntegrationsSettings = true
            }
        }

        else -> {
            return false
        }
    }
    return true
}

/**
 * The song files of the music folder. A computer asks no permission to read it; the menu of a song is the
 * desktop's own, so a file is queued, liked and put in playlists as any song is.
 */
@Composable
private fun LocalFilesDestination() {
    val store = remember { KoinPlatform.getKoin().get<LocalFilesStore>() }
    val title = stringResource(Res.string.meld_local_files)
    var menuSong by remember { mutableStateOf<SongItem?>(null) }
    // Whether the video files of the folder are listed too, for their sound.
    var videos by remember { mutableStateOf(Settings.shared.meldLocalVideos) }
    LaunchedEffect(store) { store.refresh() }
    SpotifyScreenHost(title, store::refresh) {
        LocalFilesContent(
            store = store,
            granted = true,
            onRequestAccess = {},
            onPlay = { songs, index, shuffle -> songs.getOrNull(index)?.let { PlayerState.playTrack(it, songs, songsOnly = true, shuffleModeEnabled = shuffle) } },
            onShowMenu = { menuSong = it },
            currentSongId = PlayerState.currentTrack?.id,
            isPlaying = PlayerState.isPlaying,
            contentPadding = PaddingValues(bottom = 16.dp),
            videos = videos,
            onToggleVideos = {
                videos = !videos
                Settings.shared.meldLocalVideos = videos
                store.refresh()
            },
        )
    }
    menuSong?.let { song -> SongContextMenu(song = song, expanded = true, onDismiss = { menuSong = null }) }
}

/** The desktop's frame around the shared screen: back, and refresh as a button because a mouse cannot pull to refresh. */
@Composable
private fun SpotifyScreenHost(
    title: String?,
    onRefresh: () -> Unit,
    content: @Composable () -> Unit,
) {
    val navigator = LocalNavigator.current
    Box(Modifier.fillMaxSize()) {
        CollectionHeaderNavigation(
            onBackClick = { navigator.goBack() },
            title =
                if (title != null) {
                    {
                        Text(
                            text = title,
                            modifier = Modifier.padding(horizontal = 64.dp),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    null
                },
            content = content,
        )
        IconButton(
            onClick = onRefresh,
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = 8.dp),
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(MetrolistIcons.Outlined.Refresh, contentDescription = stringResource(Res.string.refresh))
        }
    }
}
