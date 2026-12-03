@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.meld.ios

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.spotify_login_title
import com.metrolist.shared.playlistimport.awaitProviderCredentials
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.suspendCancellableCoroutine
import org.jetbrains.compose.resources.stringResource
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.UIKit.UIDevice
import platform.WebKit.WKHTTPCookieStore
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.WebKit.WKWindowFeatures
import platform.darwin.NSObject
import kotlin.coroutines.resume

private const val LOGIN_URL = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

/**
 * The window Spotify is signed in through on iOS: Spotify's own page in a web view, over the whole screen.
 * It calls [onCookie] with `sp_dc` as soon as the page has a session, or [onDismiss] when it is closed.
 */
@OptIn(ExperimentalForeignApi::class)
@Composable
internal fun SpotifyLoginWindow(
    onCookie: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var webView by remember { mutableStateOf<WKWebView?>(null) }
    val popups = remember { SamePagePopups() }
    val currentOnCookie by rememberUpdatedState(onCookie)
    LaunchedEffect(webView) {
        val view = webView ?: return@LaunchedEffect
        val cookies = view.configuration.websiteDataStore.httpCookieStore
        currentOnCookie(awaitProviderCredentials { cookies.spotifySession() })
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(Res.string.spotify_login_title)) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss, shapes = IconButtonDefaults.shapes()) {
                            Icon(MetrolistIcons.Outlined.Close, contentDescription = stringResource(Res.string.close))
                        }
                    },
                )
            },
        ) { padding ->
            UIKitView(
                factory = {
                    val configuration =
                        WKWebViewConfiguration().apply {
                            // As the app's own sign-in to YouTube says it: Google turns away a page that names no browser.
                            applicationNameForUserAgent = "Version/${UIDevice.currentDevice.systemVersion} Safari/604.1"
                        }
                    WKWebView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0), configuration = configuration).apply {
                        UIDelegate = popups
                        allowsBackForwardNavigationGestures = true
                        loadRequest(NSURLRequest.requestWithURL(requireNotNull(NSURL.URLWithString(LOGIN_URL))))
                        webView = this
                    }
                },
                modifier = Modifier.fillMaxSize().padding(padding),
                onRelease = {
                    it.stopLoading()
                    it.UIDelegate = null
                    if (webView === it) webView = null
                },
            )
        }
    }
}

/**
 * Signs the sign-in window out of Spotify. The window keeps Spotify's web session after Meld has taken its
 * cookie: without this, "Connect" after "Disconnect" signs straight back in to the account that was just
 * removed. Only Spotify's cookies are removed: the same store holds the sign-in to YouTube Music.
 */
internal fun forgetSpotifyWebSession() {
    val store = WKWebsiteDataStore.defaultDataStore().httpCookieStore
    store.getAllCookies { cookies ->
        val spotify = cookies.orEmpty().filterIsInstance<NSHTTPCookie>().filter { it.isSpotify() }
        spotify.forEach { store.deleteCookie(it, completionHandler = null) }
    }
}

/** The `sp_dc` cookie, once Spotify has set it. */
private suspend fun WKHTTPCookieStore.spotifySession(): String? =
    suspendCancellableCoroutine { continuation ->
        getAllCookies { cookies ->
            val session = cookies.orEmpty().filterIsInstance<NSHTTPCookie>().firstOrNull { it.name == "sp_dc" && it.isSpotify() }
            if (continuation.isActive) continuation.resume(session?.value?.takeIf(String::isNotEmpty))
        }
    }

private fun NSHTTPCookie.isSpotify(): Boolean = domain.removePrefix(".").let { it == "spotify.com" || it.endsWith(".spotify.com") }

/** "Continue with Google" opens a new window, which a web view does not have: the page is loaded in this one. */
private class SamePagePopups :
    NSObject(),
    WKUIDelegateProtocol {
    override fun webView(
        webView: WKWebView,
        createWebViewWithConfiguration: WKWebViewConfiguration,
        forNavigationAction: WKNavigationAction,
        windowFeatures: WKWindowFeatures,
    ): WKWebView? {
        forNavigationAction.request.takeIf { it.URL?.scheme in setOf("http", "https") }?.let(webView::loadRequest)
        return null
    }
}
