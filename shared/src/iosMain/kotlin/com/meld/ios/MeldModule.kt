package com.meld.ios

import com.meld.spotify.meldModule
import com.meld.spotify.playback.mobileQueueTarget
import com.meld.spotify.ui.SpotifySignInWindow
import org.koin.core.module.Module

/** What only iOS can supply to Meld: the window Spotify is signed in through. The player is the shared mobile app's. */
val meldModule: Module =
    meldModule(
        queueTarget = { scope -> mobileQueueTarget(scope) },
        onLogout = ::forgetSpotifyWebSession,
        signInWindow = SpotifySignInWindow { onCookie, onDismiss -> SpotifyLoginWindow(onCookie, onDismiss) },
    )
