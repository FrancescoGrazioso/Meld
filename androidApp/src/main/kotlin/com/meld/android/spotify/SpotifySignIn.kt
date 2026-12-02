package com.meld.android.spotify

import android.webkit.CookieManager
import androidx.compose.runtime.Composable
import com.meld.spotify.ui.rememberSpotifySignIn
import com.metrolist.android.spotifyimport.SpotifyLoginScreen
import io.ktor.http.Url

/** Android's part of the Spotify sign-in: upstream's login screen as the window that captures the cookie. */
@Composable
fun rememberSpotifySignIn(): (() -> Unit)? =
    rememberSpotifySignIn { onCookie, onDismiss ->
        SpotifyLoginScreen(
            isAuthenticating = false,
            authenticationError = null,
            onClearAuthenticationError = {},
            onSessionCookie = onCookie,
            onNavigateBack = onDismiss,
        )
    }

private val SPOTIFY_WEB_PAGES = listOf("https://accounts.spotify.com/", "https://open.spotify.com/", "https://www.spotify.com/")

/**
 * Signs the sign-in window out of Spotify. The window is a browser of its own and keeps Spotify's web
 * session after Meld has taken its cookie: without this, "Connect" after "Disconnect" signs straight back
 * in to the account that was just removed, and no other account can be chosen.
 *
 * Only Spotify's cookies are removed, one by one: the same store holds the sign-in to YouTube Music.
 */
fun forgetSpotifyWebSession() {
    val cookies = CookieManager.getInstance()
    SPOTIFY_WEB_PAGES.forEach { page ->
        cookies
            .getCookie(page)
            .orEmpty()
            .split(';')
            .map { it.substringBefore('=').trim() }
            .filter(String::isNotEmpty)
            .forEach { name ->
                // Set for the whole of spotify.com or for the one host: each is removed as it was set.
                cookies.setCookie(page, "$name=; Max-Age=0; Path=/; Domain=.spotify.com; Secure")
                cookies.setCookie(page, "$name=; Max-Age=0; Path=/; Secure")
            }
    }
    cookies.flush()
}

private val REGIONAL_GOOGLE_ACCOUNTS = Regex("""accounts\.google\.(com?\.)?[a-z]{2}""")

/**
 * Whether [url] is a step of Google's own sign-in, which "Continue with Google" on Spotify's page goes
 * through: after the password Google sets its session on `accounts.youtube.com`, and it can pass through
 * other hosts of its own and through the accounts host of a country. Upstream's sign-in window knows
 * `accounts.google.com` alone for Spotify and hands every other page to the browser, where the sign-in
 * started here cannot be finished.
 */
internal fun isGoogleSignInStep(url: String): Boolean {
    val parsed = runCatching { Url(url) }.getOrNull() ?: return false
    if (parsed.protocol.name != "https" || parsed.port != 443 || parsed.user != null || parsed.password != null) return false
    val host = parsed.host.lowercase()
    return host == "accounts.youtube.com" || host == "google.com" || host.endsWith(".google.com") || REGIONAL_GOOGLE_ACCOUNTS.matches(host)
}
