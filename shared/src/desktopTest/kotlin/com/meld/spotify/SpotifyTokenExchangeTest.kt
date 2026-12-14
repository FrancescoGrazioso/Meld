package com.meld.spotify

import com.metrolist.shared.spotifyimport.SpotifyImportManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import meow.nyx.spotlib.SpotifyAuthException
import meow.nyx.spotlib.SpotifySession
import meow.nyx.spotlib.SpotifySessionExpiredException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** What Spotify answers to a token request, as seen from the devices of the people who installed 1.0.0. */
class SpotifyTokenExchangeTest {
    private val spotifyNow = 1_800_000_000_000L
    private val token = """{"accessToken":"fresh","accessTokenExpirationTimestampMs":${spotifyNow + 3_600_000},"isAnonymous":false}"""
    private val paths = mutableListOf<String>()

    // Spotify takes a code that is right on its own clock, in either of the two places, and refuses the rest with 400.
    private fun MockRequestHandleScope.spotify(request: HttpRequestData): HttpResponseData {
        paths += request.url.encodedPath
        if (request.url.encodedPath == "/api/server-time") return respond("""{"serverTime":${spotifyNow / 1000}}""")
        val good = SpotifyTotp.code(spotifyNow)
        val sent = listOf(request.url.parameters["totp"], request.url.parameters["totpServer"])
        return if (good in sent) respond(token) else respond("""{"error":{"code":400}}""", HttpStatusCode.BadRequest)
    }

    private fun client(
        deviceNow: Long,
        answer: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { spotify(it) },
    ) = SpotifyWebClient(HttpClient(MockEngine { answer(it) }), { deviceNow }, {})

    @Test
    fun aDeviceWhoseClockIsRightAsksOnce() =
        runTest {
            assertEquals("fresh", client(spotifyNow).fetchAccessToken().accessToken)
            assertEquals(listOf("/api/token"), paths)
        }

    @Test
    fun aDeviceWhoseClockIsOffStillGetsItsToken() =
        runTest {
            // The clocks seen in the reports: from three minutes behind to half an hour ahead.
            for (skew in listOf(-203_000L, 100_000L, 1_706_000L)) {
                paths.clear()
                val client = client(spotifyNow + skew)
                assertEquals("fresh", client.fetchAccessToken().accessToken)
                assertEquals(listOf("/api/token", "/api/server-time", "/api/token"), paths)
                // What it learnt holds for the next exchange.
                assertEquals("fresh", client.fetchAccessToken().accessToken)
                assertEquals(4, paths.size)
            }
        }

    @Test
    fun aRefusalThatIsNotTheClockIsNotRepeated() =
        runTest {
            val client =
                client(spotifyNow) { request ->
                    paths += request.url.encodedPath
                    if (request.url.encodedPath == "/api/server-time") {
                        respond("""{"serverTime":${spotifyNow / 1000}}""")
                    } else {
                        respond("", HttpStatusCode.BadRequest)
                    }
                }
            assertEquals(400, assertFailsWith<SpotifyTokenStatusException> { client.fetchAccessToken() }.status)
            assertEquals(listOf("/api/token", "/api/server-time"), paths)
        }

    @Test
    fun aRefusalStandsWhenSpotifyDoesNotTellTheTime() =
        runTest {
            val client = client(spotifyNow + 600_000) { respond("", HttpStatusCode.BadRequest) }
            assertEquals(400, assertFailsWith<SpotifyTokenStatusException> { client.fetchAccessToken() }.status)
        }

    // Spotify's real answer to a session cookie it has dropped: the app used to read it as JSON and crash at every start.
    private fun MockRequestHandleScope.sessionRefused(): HttpResponseData {
        val target = "/api/token?reason=init&productType=web-player&totp=123456&totpServer=123456&totpVer=61&_authfailed=1"
        return respond("Redirecting to $target.", HttpStatusCode.Found, headersOf(HttpHeaders.Location, target))
    }

    @Test
    fun aSessionCookieSpotifyDroppedIsAnExpiredSession() =
        runTest {
            val error = assertFailsWith<SpotifySessionExpiredException> { client(spotifyNow) { sessionRefused() }.fetchAccessToken() }
            assertFalse("123456" in error.message.orEmpty())
        }

    @Test
    fun theAppAsksToSignInAgainWhenTheSessionWasDropped() =
        runTest {
            var stored = SpotifyImportManager.sessionJsonForTest(SpotifySession(cookies = mapOf("sp_dc" to "login")))
            val api = SpotifyApi(HttpClient(MockEngine { sessionRefused() }), { stored }, { stored = it }, hashesUrl = null, clock = { spotifyNow })
            api.use { assertFailsWith<SpotifyError.SessionExpired> { it.profile() } }
        }

    @Test
    fun aDeviceWhoseClockIsAnHourAheadDoesNotAskForATokenAtEveryRequest() =
        runTest {
            // The token lasts an hour on Spotify's clock, and Spotify hands the same one out while it lasts. On a
            // device ninety minutes ahead it looked expired at once, and every request began with a token exchange.
            val deviceNow = spotifyNow + 90 * 60_000
            var stored = SpotifyImportManager.sessionJsonForTest(SpotifySession(cookies = mapOf("sp_dc" to "login")))
            val engine =
                MockEngine { request ->
                    when (request.url.host) {
                        "open.spotify.com" -> spotify(request)
                        "clienttoken.spotify.com" -> respond("""{"granted_token":{"token":"granted"}}""")
                        else -> respond("""{"data":{"me":{"profile":{"uri":"spotify:user:u1","name":"Tester","avatar":{"sources":[]}}}}}""")
                    }
                }
            SpotifyApi(HttpClient(engine), { stored }, { stored = it }, hashesUrl = null, clock = { deviceNow }).use { api ->
                repeat(4) { api.profile() }
            }
            // One refused, the time asked once, one accepted: and no more for the three requests that follow.
            assertEquals(listOf("/api/token", "/api/server-time", "/api/token"), paths)
        }

    @Test
    fun anAnswerThatIsNotATokenIsAnErrorAndNotACrash() =
        runTest {
            for (body in listOf("<html>totp=123456</html>", "Redirecting to /somewhere.", "")) {
                val error = assertFailsWith<SpotifyAuthException> { client(spotifyNow) { respond(body) }.fetchAccessToken() }
                assertFalse("123456" in error.message.orEmpty())
            }
            // A redirect that is not the dropped session is a request Spotify changed, never a token.
            val moved = client(spotifyNow) { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/elsewhere")) }
            assertEquals(302, assertFailsWith<SpotifyTokenStatusException> { moved.fetchAccessToken() }.status)
        }

    @Test
    fun aClientTokenAnswerThatIsNotJsonIsAnErrorAndNotACrash() =
        runTest {
            assertFailsWith<SpotifyAuthException> { client(spotifyNow) { respond("<html></html>") }.fetchClientToken() }
        }
}
