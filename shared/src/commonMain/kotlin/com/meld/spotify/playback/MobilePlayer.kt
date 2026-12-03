package com.meld.spotify.playback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.PlayerSession
import com.metrolist.shared.ui.playback.PlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The player of the shared mobile app: its controller, and the session the app reads its queue through. */
private class MobilePlayer(
    val controller: PlaybackController,
    val session: PlayerSession,
)

/** The app builds its player after Koin has started, and builds another when it reopens its database. */
private val mobilePlayer = MutableStateFlow<MobilePlayer?>(null)

/** Hands the shared mobile app's player to Meld for as long as the app shows it. */
@Composable
fun MeldMobilePlayer(
    controller: PlaybackController,
    session: PlayerSession,
) {
    DisposableEffect(controller, session) {
        val player = MobilePlayer(controller, session)
        mobilePlayer.value = player
        onDispose { mobilePlayer.compareAndSet(player, null) }
    }
}

/**
 * The shared mobile app's player as the Spotify feeder sees it, on any platform that app runs on. It follows
 * the player the app has at the moment: before there is one the queue is empty and nothing is played, which
 * is what a queue left unfinished waits through at the start of the app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun mobileQueueTarget(scope: CoroutineScope): SpotifyQueueTarget =
    PlayerQueueTarget(
        scope = scope,
        queueState =
            mobilePlayer
                .flatMapLatest { it?.session?.queueState ?: flowOf(MusicQueueState()) }
                .map { it.queued() }
                .stateIn(scope, SharingStarted.Eagerly, MusicQueueState()),
        shuffleEnabled =
            mobilePlayer
                .flatMapLatest { it?.session?.shuffleModeEnabled ?: flowOf(false) }
                .stateIn(scope, SharingStarted.Eagerly, false),
        play = { songs, title -> mobilePlayer.value?.controller?.playQueue(songs, queueTitle = title) },
        enqueue = { mobilePlayer.value?.controller?.addToQueue(it) },
        enqueueNext = { mobilePlayer.value?.controller?.playNext(it) },
        reorder = { keys -> mobilePlayer.value?.session?.reorderQueueEntries(keys) == true },
        toggleShuffle = { mobilePlayer.value?.controller?.toggleShuffle() },
    )

/**
 * The queue without the session's suggestions, which it lists behind the queued songs under keys below
 * zero: they are not in the player's queue, and a new order that names them is refused.
 */
internal fun MusicQueueState.queued(): MusicQueueState = copy(entries = entries.filter { it.key >= 0 })
