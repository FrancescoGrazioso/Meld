@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.meld.spotify.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.meld.spotify.playback.MeldMobilePlayer
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.playback.PlayerSession
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.mobile.MobileRoute
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.navigation.SpotifySettingsScreen
import com.metrolist.shared.ui.playback.PlaybackController
import org.jetbrains.compose.resources.stringResource

/**
 * Meld's part of the shared mobile app that is there whatever the screen shows: its player, for the Spotify
 * feeder, and the dialogs and notices any screen can open.
 */
@Composable
internal fun SpotifyMobileApp(
    controller: PlaybackController,
    session: PlayerSession,
) {
    MeldMobilePlayer(controller, session)
    SpotifyPlaylistPickerHost()
}

/**
 * Lets Meld's screens open their routes in the shared mobile app, whose routes are its own. The Spotify
 * settings are a page of the app's integrations; every other route is shown by [SpotifyMobileScreen].
 */
@Composable
internal fun SpotifyMobileRoutes(
    open: (MobileRoute) -> Unit,
    content: @Composable () -> Unit,
) {
    val current by rememberUpdatedState(open)
    // One function for the life of the app: a new one at each recomposition would redraw every route below.
    val opener =
        remember {
            { screen: Screen -> current(if (screen == SpotifySettingsScreen) MobileRoute.Integrations else MobileRoute.Meld(screen)) }
        }
    CompositionLocalProvider(LocalSpotifyRoutes provides opener, content = content)
}

/**
 * A route of Meld's in the shared mobile app: the top bar with back, and room for the mini player below the
 * list. [modifier] carries the app's own insets, the status bar among them. Refresh is the pull gesture.
 */
@Composable
internal fun SpotifyMobileScreen(
    screen: Screen,
    onBack: () -> Unit,
    bottomContentPadding: Dp,
    modifier: Modifier = Modifier,
) {
    SpotifyScreen(screen, spotifyRouteOpener(), onBack) { title, _, content ->
        Scaffold(
            modifier = modifier,
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0),
            topBar = {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                            Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                        }
                    },
                    windowInsets = WindowInsets(0),
                )
            },
        ) { padding ->
            content(PaddingValues(top = padding.calculateTopPadding(), bottom = bottomContentPadding))
        }
    }
}
