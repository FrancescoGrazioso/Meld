package com.meld.spotify.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.metrolist.shared.ui.navigation.LocalNavigator
import com.metrolist.shared.ui.navigation.Screen

/** How Meld's screens open a route in a host that has no navigator of upstream's; such a host provides it. */
val LocalSpotifyRoutes = staticCompositionLocalOf<((Screen) -> Unit)?> { null }

/** The way a screen of Meld's opens a route here: the host's own where it gave one, upstream's navigator otherwise. */
@Composable
internal fun spotifyRouteOpener(): (Screen) -> Unit = LocalSpotifyRoutes.current ?: LocalNavigator.current::navigate
