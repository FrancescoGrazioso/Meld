@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.meld.android.local

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.meld.local.LocalCovers
import com.meld.local.LocalFilesContent
import com.meld.local.LocalFilesStore
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.extensions.findActivity
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.ui.menu.SongMenu
import com.metrolist.android.ui.navTabMetadata
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.meld_local_cover_change
import com.metrolist.shared.generated.resources.meld_local_cover_change_description
import com.metrolist.shared.generated.resources.meld_local_cover_remove
import com.metrolist.shared.generated.resources.meld_local_files
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings as AppSettings
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.LocalFilesScreen
import com.metrolist.shared.ui.navigation.Navigator
import com.metrolist.shared.ui.tv.tvFocusHighlight
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/** The route of the device's song files, added to the app's entry provider. */
fun EntryProviderScope<NavKey>.localFilesEntries(navigator: Navigator) {
    entry<LocalFilesScreen>(metadata = navTabMetadata) { LocalFilesHost(navigator) }
}

/**
 * Android's frame around the shared list, and the permission it stands on. Android stops showing its dialog
 * once the user has said no twice; from then on the button opens the app's page in the system settings,
 * the only place left to change it.
 */
@Composable
private fun LocalFilesHost(navigator: Navigator) {
    val context = LocalContext.current
    val store = koinInject<LocalFilesStore>()
    val connection = LocalPlayerConnection.current ?: return
    val currentSong by connection.currentSong.collectAsState()
    val isPlaying by connection.isPlaying.collectAsState()
    val miniPlayerInset = LocalMiniPlayerBottomInset.current
    var granted by remember { mutableStateOf(context.canReadLocalFiles()) }
    var refused by remember { mutableStateOf(false) }
    var menuSong by remember { mutableStateOf<SongItem?>(null) }
    val covers = koinInject<LocalCovers>()
    val chosenCovers by covers.covers.collectAsState()
    val scope = rememberCoroutineScope()
    // The song whose cover is being picked: the system picker answers after the menu has closed.
    var coverFor by rememberSaveable { mutableStateOf<String?>(null) }
    val pickCover =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
            val songId = coverFor
            coverFor = null
            if (picked != null && songId != null) scope.launch { runCatching { covers.set(songId, picked.toString()) } }
        }
    val title = stringResource(Res.string.meld_local_files)
    val request =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            granted = allowed
            val activity = context.findActivity()
            refused = !allowed && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, localFilesPermission)
        }
    // Whether the video files are listed too, for their sound. It holds only while their own permission does: switched
    // on, the permission is asked for first; taken away in the system settings, the videos are gone from the list.
    var videos by remember { mutableStateOf(AppSettings.shared.meldLocalVideos && context.canReadLocalVideos()) }
    var videosRefused by remember { mutableStateOf(false) }

    fun listVideos(on: Boolean) {
        AppSettings.shared.meldLocalVideos = on
        videos = on
        store.refresh()
    }
    val requestVideos =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            val activity = context.findActivity()
            if (allowed) {
                listVideos(true)
            } else {
                videosRefused = activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, localVideosPermission)
            }
        }
    // Coming back from the system settings, or from another app that added a file.
    LifecycleResumeEffect(Unit) {
        granted = context.canReadLocalFiles()
        videos = AppSettings.shared.meldLocalVideos && context.canReadLocalVideos()
        if (granted) store.refresh() else store.forget()
        onPauseOrDispose {}
    }
    LaunchedEffect(granted) { if (granted) store.refresh() }
    Scaffold(
        modifier = Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(
                        onClick = { navigator.goBack() },
                        modifier = Modifier.tvFocusHighlight(CircleShape),
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                },
            )
        },
    ) { padding ->
        LocalFilesContent(
            store = store,
            granted = granted,
            onRequestAccess = {
                if (refused) {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } else {
                    request.launch(localFilesPermission)
                }
            },
            onPlay = { songs, index, shuffle ->
                connection.playQueue(songs, startIndex = index, queueTitle = title, finite = true, shuffleModeEnabled = shuffle)
            },
            onShowMenu = { menuSong = it },
            currentSongId = currentSong?.id,
            isPlaying = isPlaying,
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = miniPlayerInset),
            videos = videos,
            onToggleVideos = {
                when {
                    videos -> listVideos(false)
                    context.canReadLocalVideos() -> listVideos(true)
                    // Android no longer shows its dialog: the app's page in the system settings is where it is given.
                    videosRefused ->
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    else -> requestVideos.launch(localVideosPermission)
                }
            },
        )
    }
    // The app's own song menu: queue, like, playlists, details. A file has no radio, no download and no link to share.
    menuSong?.let { song ->
        SongMenu(
            song = song,
            isLiked = SongLikeState.isLikedAsState(song.id),
            onDismiss = { menuSong = null },
            onPlayNext = { connection.addToQueue(listOf(song), playNext = true) },
            onAddToQueue = { connection.addToQueue(listOf(song)) },
            onLike = { SongLikeState.toggleLike(song) },
            additionalActions =
                listOfNotNull(
                    PlayerMenuAction(
                        MetrolistIcons.Outlined.Image,
                        stringResource(Res.string.meld_local_cover_change),
                        stringResource(Res.string.meld_local_cover_change_description),
                    ) {
                        menuSong = null
                        coverFor = song.id
                        pickCover.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    PlayerMenuAction(MetrolistIcons.Outlined.Delete, stringResource(Res.string.meld_local_cover_remove)) {
                        menuSong = null
                        scope.launch { covers.clear(song.id) }
                    }.takeIf { song.id in chosenCovers },
                ),
        )
    }
}
