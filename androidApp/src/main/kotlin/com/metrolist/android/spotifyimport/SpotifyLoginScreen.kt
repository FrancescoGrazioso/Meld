@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.spotifyimport

import com.meld.android.spotify.isGoogleSignInStep
import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import com.metrolist.android.playlistimport.ProviderLoginWindow
import com.metrolist.android.ui.isTrustedLoginUrl
import com.metrolist.android.ui.openExternalLoginUrl
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.spotify_login_page_failed
import com.metrolist.shared.generated.resources.spotify_sign_in
import com.metrolist.shared.generated.resources.spotify_sign_in_again
import com.metrolist.shared.playlistimport.awaitProviderCredentials
import com.metrolist.shared.spotifyimport.spotifySessionCookie
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.utils.BlockScreenshots
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import timber.log.Timber

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyLoginScreen(
    isAuthenticating: Boolean,
    authenticationError: String?,
    onClearAuthenticationError: () -> Unit,
    onSessionCookie: (String) -> Unit,
    onNavigateBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    BlockScreenshots()
    val currentOnSessionCookie by rememberUpdatedState(onSessionCookie)
    var webView by remember { mutableStateOf<WebView?>(null) }
    var isPageLoading by remember { mutableStateOf(true) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var submittedCookie by remember { mutableStateOf<String?>(null) }

    fun submitCookieIfAvailable() {
        val cookie = spotifySessionCookie(CookieManager.getInstance().getCookie(SPOTIFY_OPEN_URL)) ?: return
        if (cookie == submittedCookie) return
        submittedCookie = cookie
        Timber.tag(TAG).i("Spotify WebView session cookie detected")
        currentOnSessionCookie(cookie)
        clearSpotifySessionCookie()
    }

    LaunchedEffect(webView, authenticationError) {
        if (webView == null || authenticationError != null) return@LaunchedEffect
        awaitProviderCredentials {
            spotifySessionCookie(CookieManager.getInstance().getCookie(SPOTIFY_OPEN_URL))
        }
        submitCookieIfAvailable()
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.apply {
                stopLoading()
                removeAllViews()
                destroy()
            }
            Timber.tag(TAG).d("Spotify login WebView destroyed")
        }
    }

    ProviderLoginWindow(onDismissRequest = onNavigateBack) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(Res.string.spotify_sign_in)) },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack, shapes = IconButtonDefaults.shapes()) {
                            Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            },
        ) { paddingValues ->
            Box(Modifier.fillMaxSize().padding(paddingValues)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { webViewContext ->
                        WebView(webViewContext).apply webView@{
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            webView = this
                            CookieManager.getInstance().apply {
                                setAcceptCookie(true)
                                setAcceptThirdPartyCookies(this@webView, true)
                            }
                            val requestedWith = installRequestedWithOverride(this)
                            Timber.tag(TAG).d("Spotify WebView requested-with header: %s", requestedWith)
                            webViewClient =
                                object : WebViewClient() {
                                    override fun onPageStarted(
                                        view: WebView,
                                        url: String?,
                                        favicon: Bitmap?,
                                    ) {
                                        isPageLoading = true
                                        pageError = null
                                        if (requestedWith == REQUESTED_WITH_ON_PAGE_STARTED && isSpotifyHost(url?.toUri()?.host)) {
                                            view.evaluateJavascript(REQUESTED_WITH_OVERRIDE_JS, null)
                                        }
                                        if (view.context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                                            view.evaluateJavascript(REFUSALS_TO_CONSOLE, null)
                                        }
                                        url?.toUri()?.let { Timber.tag(TAG).d("Spotify WebView loading host=%s path=%s", it.host, it.path) }
                                    }

                                    override fun onPageFinished(
                                        view: WebView,
                                        url: String?,
                                    ) {
                                        isPageLoading = false
                                        url?.toUri()?.let { Timber.tag(TAG).d("Spotify WebView loaded host=%s path=%s", it.host, it.path) }
                                        submitCookieIfAvailable()
                                    }

                                    override fun onReceivedError(
                                        view: WebView,
                                        request: WebResourceRequest,
                                        error: WebResourceError,
                                    ) {
                                        if (!request.isForMainFrame) return
                                        Timber.tag(TAG).w(
                                            "Spotify WebView failed code=%d host=%s",
                                            error.errorCode,
                                            request.url.host,
                                        )
                                        isPageLoading = false
                                        scope.launch { pageError = getString(Res.string.spotify_login_page_failed, error.description) }
                                    }

                                    // What Spotify answers when a step of the sign-in is refused: the page only says
                                    // "Something went wrong". Host, path and status, never the query or the body.
                                    override fun onReceivedHttpError(
                                        view: WebView,
                                        request: WebResourceRequest,
                                        errorResponse: WebResourceResponse,
                                    ) {
                                        Timber.tag(TAG).w(
                                            "Spotify WebView http %d %s host=%s path=%s mainFrame=%b",
                                            errorResponse.statusCode,
                                            request.method,
                                            request.url.host,
                                            request.url.path,
                                            request.isForMainFrame,
                                        )
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView,
                                        request: WebResourceRequest,
                                    ): Boolean {
                                        if (!request.isForMainFrame ||
                                            isTrustedLoginUrl(request.url.toString(), "https://accounts.spotify.com") ||
                                            // Meld: "Continue with Google" passes through more of Google's hosts than the one upstream knows.
                                            isGoogleSignInStep(request.url.toString())
                                        ) {
                                            return false
                                        }
                                        // Meld: where the sign-in leaves the app for the browser, which a sign-in rarely survives.
                                        Timber.tag(TAG).w("Spotify WebView leaves for host=%s path=%s", request.url.host, request.url.path)
                                        openExternalLoginUrl(view.context, request.url.toString())
                                        return true
                                    }
                                }
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                allowFileAccess = false
                                allowContentAccess = false
                                cacheMode = WebSettings.LOAD_DEFAULT
                                userAgentString = WebSettings.getDefaultUserAgent(webViewContext)
                            }
                            webChromeClient =
                                object : WebChromeClient() {
                                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                        if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR ||
                                            message.messageLevel() == ConsoleMessage.MessageLevel.WARNING
                                        ) {
                                            Timber.tag(TAG).w(
                                                "Spotify WebView console %s: %s",
                                                message.messageLevel(),
                                                message.message().take(300),
                                            )
                                        }
                                        return true
                                    }
                                }
                            loadUrl(SPOTIFY_LOGIN_URL)
                        }
                    },
                )

                if ((isPageLoading || isAuthenticating) && pageError == null && authenticationError == null) {
                    ContainedLoadingIndicator(Modifier.align(Alignment.Center))
                }

                (authenticationError ?: pageError)?.let { error ->
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = error,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Button(
                                onClick = {
                                    submittedCookie = null
                                    pageError = null
                                    onClearAuthenticationError()
                                    webView?.reload()
                                },
                                modifier = Modifier.padding(top = 16.dp),
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Text(stringResource(Res.string.retry))
                            }
                            if (authenticationError != null) {
                                Button(
                                    onClick = {
                                        submittedCookie = null
                                        pageError = null
                                        onClearAuthenticationError()
                                        clearSpotifySessionCookie()
                                        webView?.loadUrl(SPOTIFY_LOGIN_URL)
                                    },
                                    modifier = Modifier.padding(top = 8.dp),
                                    shapes = ButtonDefaults.shapes(),
                                ) {
                                    Text(stringResource(Res.string.spotify_sign_in_again))
                                }
                            }
                        }
                    }
                }
            }
        }

        BackHandler {
            if (webView?.canGoBack() == true && authenticationError == null && pageError == null) {
                webView?.goBack()
            } else {
                onNavigateBack()
            }
        }
    }
}

private fun clearSpotifySessionCookie() {
    CookieManager.getInstance().apply {
        setCookie(SPOTIFY_OPEN_URL, "sp_dc=; Max-Age=0; Path=/; Domain=.spotify.com; Secure")
        flush()
    }
    Timber.tag(TAG).i("Cleared stale Spotify WebView session cookie")
}

private const val TAG = "SpotifyImport"

private fun isSpotifyHost(host: String?): Boolean = host == "spotify.com" || host?.endsWith(".spotify.com") == true

/**
 * Android WebView sends the app's package name in `X-Requested-With` on every request. Since 2026-12-01
 * Spotify's `/login/code/send` answers HTTP 400 `internal_error` ("Something went wrong" right after the
 * email step) when that header says `com.meld.app`, while the same build under another package, a debug
 * build for one, gets Spotify's captcha and signs in. So the header must not carry the package:
 * - where the WebView supports it, the header is not sent at all;
 * - otherwise Spotify's pages set it themselves to the browser value `XMLHttpRequest` on their own
 *   requests ([REQUESTED_WITH_OVERRIDE_JS]); WebView only adds the package when the header is missing.
 *
 * Returns how the header is handled, for the log. The same fix is on Meld's pre-KMP line.
 */
private fun installRequestedWithOverride(webView: WebView): String =
    when {
        WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST) -> {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(webView.settings, emptySet())
            "removed"
        }

        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) -> {
            WebViewCompat.addDocumentStartJavaScript(webView, REQUESTED_WITH_OVERRIDE_JS, setOf("https://*.spotify.com"))
            "documentStart"
        }

        else -> {
            REQUESTED_WITH_ON_PAGE_STARTED
        }
    }

private const val REQUESTED_WITH_ON_PAGE_STARTED = "pageStarted"

/** Sets `X-Requested-With: XMLHttpRequest` on the page's same-origin fetch and XHR requests. */
private const val REQUESTED_WITH_OVERRIDE_JS = """
(() => {
  if (window.__meldRequestedWith) return;
  window.__meldRequestedWith = true;
  const value = 'XMLHttpRequest';
  const sameOrigin = (url) => {
    try { return new URL(url, location.href).origin === location.origin; } catch (e) { return false; }
  };
  const originalFetch = window.fetch;
  window.fetch = function (input, init) {
    const request = new Request(input, init);
    if (!sameOrigin(request.url) || request.headers.has('X-Requested-With')) return originalFetch.call(this, request);
    const headers = new Headers(request.headers);
    headers.set('X-Requested-With', value);
    return originalFetch.call(this, new Request(request, { headers }));
  };
  const open = XMLHttpRequest.prototype.open;
  const send = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function (method, url) {
    this.__meldSameOrigin = sameOrigin(url);
    return open.apply(this, arguments);
  };
  XMLHttpRequest.prototype.send = function () {
    if (this.__meldSameOrigin) {
      try { this.setRequestHeader('X-Requested-With', value); } catch (e) {}
    }
    return send.apply(this, arguments);
  };
})();
"""

/**
 * Debug builds only: what Spotify answers when it refuses a step of the sign-in, written to the page's
 * console, which goes to the log. Only answers of 400 and over, and of those the path and the start of
 * the body, which names the reason; never what the page sent.
 */
private const val REFUSALS_TO_CONSOLE =
    """
    (function () {
      if (window.__meldRefusals) return;
      window.__meldRefusals = true;
      var original = window.fetch;
      if (!original) return;
      window.fetch = function () {
        return original.apply(this, arguments).then(function (response) {
          if (response.status >= 400) {
            var path = '';
            try { path = new URL(response.url).pathname; } catch (e) {}
            response.clone().text().then(function (body) {
              console.warn('refused ' + response.status + ' ' + path + ' ' + body.slice(0, 200));
            }).catch(function () {});
          }
          return response;
        });
      };
    })();
    """
private const val SPOTIFY_OPEN_URL = "https://open.spotify.com/"
private const val SPOTIFY_LOGIN_URL =
    "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
