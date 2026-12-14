package com.meld.spotify

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import meow.nyx.spotlib.SpotifyAuthException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The token exchanges against what Spotify actually answers. A refused token request comes back as the redirect
 * page below rather than JSON, and must stay a Spotify error: no caller handles a serialization error.
 */
class SpotifyTokenResponseTest {
    private val redirectPage =
        "Redirecting to /api/token?reason=init&productType=web-player" +
            "&totp=267021&totpServer=267021&totpVer=61&_authfailed=1."

    private val accessToken = """{"accessToken":"token","accessTokenExpirationTimestampMs":123,"isAnonymous":false}"""

    private val clientToken = """{"granted_token":{"token":"client-token"}}"""

    @Test
    fun aRejectedTokenRequestIsAStatusFailure() =
        runTest {
            val failure =
                assertFailsWith<SpotifyTokenStatusException> {
                    withClient(redirectPage, HttpStatusCode.Found) { it.fetchAccessToken() }
                }
            assertEquals(302, failure.status)
        }

    @Test
    fun anUnreadableAccessTokenIsAnAuthFailure() =
        runTest {
            assertFailsWith<SpotifyAuthException> {
                withClient(redirectPage, HttpStatusCode.OK) { it.fetchAccessToken() }
            }
        }

    @Test
    fun anAccessTokenIsRead() =
        runTest {
            val token = withClient(accessToken, HttpStatusCode.OK) { it.fetchAccessToken() }
            assertEquals("token", token.accessToken)
            assertEquals(123L, token.accessTokenExpirationTimestampMs)
            assertEquals(false, token.isAnonymous)
        }

    @Test
    fun aClientTokenIsRead() =
        runTest {
            val token = withClient(clientToken, HttpStatusCode.OK) { it.fetchClientToken() }
            assertEquals("client-token", token)
        }

    @Test
    fun anUnreadableClientTokenIsAnAuthFailure() =
        runTest {
            assertFailsWith<SpotifyAuthException> {
                withClient(redirectPage, HttpStatusCode.OK) { it.fetchClientToken() }
            }
        }

    private suspend fun <T> withClient(
        body: String,
        status: HttpStatusCode,
        block: suspend (SpotifyWebClient) -> T,
    ): T {
        val http = HttpClient(MockEngine { respond(body, status) })
        return try {
            block(SpotifyWebClient(http, { 0L }, {}))
        } finally {
            http.close()
        }
    }
}
