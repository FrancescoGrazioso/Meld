package com.meld.desktop.sentry

import com.metrolist.desktop.utils.configureDesktopSentry
import io.sentry.Hint
import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The desktop app's Sentry options as they are really set: only Meld's own events get through. */
class OnlyMeldToSentryTest {
    private fun event(
        vararg frames: Pair<String, String>,
        tags: Map<String, String> = emptyMap(),
    ) = SentryEvent().apply {
        exceptions =
            listOf(
                SentryException().apply {
                    type = "IllegalStateException"
                    value = "boom"
                    stacktrace =
                        SentryStackTrace(
                            frames.map { (module, function) ->
                                SentryStackFrame().apply {
                                    this.module = module
                                    this.function = function
                                }
                            },
                        )
                },
            )
        serverName = "the-users-computer"
        tags.forEach { (key, value) -> setTag(key, value) }
    }

    private val send =
        SentryOptions()
            .also { configureDesktopSentry(it, release = "com.meld.desktop@test", environment = "test", sourceRevision = "", dsn = "") }
            .let { options ->
                // The playback diagnostics of the app under Meld go as logs: none are sent.
                assertFalse(options.logs.isEnabled)
                assertNotNull(options.beforeSend)
            }

    @Test
    fun aCrashOfTheAppUnderMeldIsNotSent() {
        assertNull(send.execute(event("com.metrolist.desktop.state.playback.PlayerState" to "play"), Hint()))
    }

    @Test
    fun aPlaybackErrorOfTheAppUnderMeldIsNotSent() {
        val playback = event("com.metrolist.shared.playback.StreamResolver" to "resolve", tags = mapOf("error.domain" to "playback", "playback.video_id" to "dQw4w9WgXcQ"))
        assertNull(send.execute(playback, Hint()))
    }

    @Test
    fun aCrashOfMeldIsSentAndStillCleanedByTheAppsOwnFilter() {
        val ours = event("com.meld.spotify.SpotifyApi" to "home")
        val sent = send.execute(ours, Hint())
        assertSame(ours, sent)
        // The app's own filter ran on it: what names the computer is gone.
        assertNull(sent?.serverName)
    }

    @Test
    fun aProblemMeldReportedIsSentButNotOnceTheAppsOwnFilterDropsIt() {
        assertNotNull(send.execute(event("kotlinx.coroutines.DispatchedTask" to "run", tags = mapOf("meld.handled" to "true")), Hint()))
        val recovered = event("com.meld.spotify.SpotifyApi" to "home", tags = mapOf("playback.recovered" to "true"))
        assertNull(send.execute(recovered, Hint()))
    }
}
