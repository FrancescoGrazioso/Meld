package com.meld.spotify

import kotlinx.coroutines.flow.StateFlow

sealed interface SpotifyConnectionState {
    data object Disconnected : SpotifyConnectionState

    data object Connecting : SpotifyConnectionState

    /** [id] is the Spotify user, null until the profile has loaded once; data kept per account is keyed by it. */
    data class Connected(
        val name: String?,
        val imageUrl: String?,
        val id: String? = null,
    ) : SpotifyConnectionState

    /** Spotify no longer accepts the session; survives a restart until the next successful sign-in. */
    data class Expired(
        val name: String?,
    ) : SpotifyConnectionState

    /**
     * Signed in, and the listener has switched Spotify off in Meld: nothing of it is shown, asked for or synced
     * until they switch it back on. Unlike [Disconnected], the session and all that is kept for the account stay.
     */
    data class Paused(
        val name: String?,
    ) : SpotifyConnectionState

    /** A sign-in that did not go through; nothing that was stored has changed. */
    data class Failed(
        val error: SpotifyError,
    ) : SpotifyConnectionState
}

/** What shared UI may know about the Spotify session. */
interface SpotifyConnection {
    val state: StateFlow<SpotifyConnectionState>

    /** Signs in with the `sp_dc` cookie captured by the platform's login window. */
    fun login(spDc: String)

    fun logout()

    /** Checks the stored session against Spotify and reloads the profile. */
    fun refresh()

    /**
     * Switches Spotify off in Meld, or back on, without touching the session: a connected account shows as
     * [SpotifyConnectionState.Paused] for as long as it is [off].
     */
    fun pause(off: Boolean) {}
}
