package com.meld.spotify.playback

import com.meld.spotify.SpotifyTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Shuffle switched off over a Spotify list that was queued while the player shuffled. The player brings back the
 * order the songs were queued in, which for such a list is the order they were drawn in: reported on Discord on
 * 22 December 2026 as "they are not in the original order even when I turn shuffle off".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyQueueUnshuffleTest {
    private val youtube = FakeYouTube()
    private val player = FakePlayer()
    private val matches = FakeMatchDao()

    private var kept = ""
    private var list: List<SpotifyTrack> = emptyList()
    private var reads = 0

    private val memory =
        SpotifyQueueMemory(
            read = { kept },
            write = { kept = it },
            content = {
                reads++
                SpotifySourceContent(list)
            },
        )

    /** A feeder on the app's player; [legacy] is the player's "legacy shuffle" setting, on as the app comes. */
    private fun TestScope.playback(
        legacy: Boolean = true,
        scope: CoroutineScope = backgroundScope,
    ): SpotifyQueuePlayback {
        player.legacyShuffle = legacy
        val resolver = SpotifyTrackResolver(matches, youtube::search, youtube::songsById, scope, { 0 })
        return SpotifyQueuePlayback(resolver, player.target(scope), scope, Random(7), memory, keepsHistory = { !legacy })
    }

    private fun yt(range: IntRange) = range.map { "yt$it" }

    private val playing get() = player.queue.currentItem()?.id

    @Test
    fun aListPlayedInOrderThenShuffledIsInItsOrderAgainWhenShuffleGoesOff() =
        runTest {
            playback().play(tracks(0..59), startIndex = 5)
            runCurrent()
            player.toggleShuffle()
            runCurrent()
            assertEquals(60, player.ids.size)
            assertNotEquals(yt(0..59), player.ids)

            player.toggleShuffle()
            runCurrent()
            assertEquals(yt(0..59), player.ids)
            assertEquals("yt5", playing)
            assertEquals("yt6", player.queue.peekNext()?.id)
        }

    @Test
    fun aListShuffledFromItsButtonIsInItsOrderWhenShuffleGoesOff() =
        runTest {
            playback().play(tracks(0..59), startIndex = 7, shuffle = true)
            runCurrent()
            assertEquals(60, player.ids.size)
            repeat(3) { player.queue.getNext() }
            runCurrent()
            val current = playing!!

            player.toggleShuffle()
            runCurrent()
            assertEquals(yt(0..59), player.ids)
            // The listener goes on from where the playing track is in the list.
            assertEquals(current, playing)
            assertEquals(player.ids.indexOf(current), player.queue.currentIndex.value)
        }

    /** The player's other shuffle: the songs already played stay in front, what is left to play is in the list's order. */
    @Test
    fun withThePlayedSongsKeptInFrontWhatIsLeftToPlayIsInTheListsOrder() =
        runTest {
            playback(legacy = false).play(tracks(0..59), startIndex = 5)
            runCurrent()
            player.toggleShuffle()
            runCurrent()
            repeat(4) { player.queue.getNext() }
            runCurrent()
            val index = player.queue.currentIndex.value
            val played = player.ids.take(index + 1)

            player.toggleShuffle()
            runCurrent()
            assertEquals(played, player.ids.take(index + 1))
            assertEquals(index, player.queue.currentIndex.value)
            assertEquals(yt(0..59) - played.toSet(), player.ids.drop(index + 1))
        }

    /** Shuffle goes off while most of the list is still to be queued: the rest comes in, each track at its place. */
    @Test
    fun whatIsQueuedAfterShuffleWentOffTakesItsPlaceInTheList() =
        runTest {
            playback().play(tracks(0..79), startIndex = 5)
            runCurrent()
            assertEquals(yt(0..15), player.ids)
            val gate = CompletableDeferred<Unit>()
            youtube.gate = gate
            player.toggleShuffle()
            runCurrent()
            // The first tracks drawn at random are still being looked up when the listener changes their mind.
            player.toggleShuffle()
            runCurrent()
            gate.complete(Unit)
            runCurrent()

            assertEquals(yt(0..79), player.ids)
            assertEquals("yt5", playing)
        }

    /** The same with nothing left to queue after the tracks that were being looked up: they are the last ones. */
    @Test
    fun theLastTracksDrawnAreInOrderTooWhenShuffleWentOffMeanwhile() =
        runTest {
            playback().play(tracks(0..18), startIndex = 5)
            runCurrent()
            assertEquals(yt(0..15), player.ids)
            val gate = CompletableDeferred<Unit>()
            youtube.gate = gate
            player.toggleShuffle()
            runCurrent()
            player.toggleShuffle()
            runCurrent()
            gate.complete(Unit)
            runCurrent()

            assertEquals(yt(0..18), player.ids)
            assertEquals("yt5", playing)
        }

    @Test
    fun whatIsQueuedAfterShuffleWentOffFollowsThePlayedSongsWhenTheyAreKept() =
        runTest {
            playback(legacy = false).play(tracks(0..79), startIndex = 5)
            runCurrent()
            val gate = CompletableDeferred<Unit>()
            youtube.gate = gate
            player.toggleShuffle()
            runCurrent()
            val index = player.queue.currentIndex.value
            val played = player.ids.take(index + 1)
            player.toggleShuffle()
            runCurrent()
            gate.complete(Unit)
            runCurrent()

            assertEquals(80, player.ids.size)
            assertEquals(played, player.ids.take(index + 1))
            assertEquals(yt(0..79) - played.toSet(), player.ids.drop(index + 1))
        }

    /** A song the listener queued is not a track of the list: it stays where the player has it. */
    @Test
    fun aSongQueuedByHandKeepsItsPlace() =
        runTest {
            playback().play(tracks(0..39), startIndex = 5)
            runCurrent()
            player.toggleShuffle()
            runCurrent()
            player.queue.playNext(ytSong("mine", "Mine"))

            player.toggleShuffle()
            runCurrent()
            assertEquals(yt(0..39), player.ids - "mine")
            assertEquals("yt5", playing)
            assertEquals("mine", player.queue.peekNext()?.id)
        }

    /** Shuffle switched on and off again over a list that is in order: nothing to put back, nothing moved. */
    @Test
    fun aListAlreadyInOrderIsLeftAlone() =
        runTest {
            playback().play(tracks(0..39), startIndex = 5)
            runCurrent()
            player.toggleShuffle()
            runCurrent()
            player.toggleShuffle()
            runCurrent()
            assertEquals(yt(0..39), player.ids)

            player.toggleShuffle()
            runCurrent()
            player.toggleShuffle()
            runCurrent()
            assertEquals(yt(0..39), player.ids)
            assertEquals("yt5", playing)
        }

    /** The app is closed on a shuffled queue and started again: shuffle goes off in the new run. */
    @Test
    fun aShuffledQueueTheAppWasClosedOnIsPutBackInOrderInTheNextRun() =
        runTest {
            list = tracks(0..39)
            val first = CoroutineScope(backgroundScope.coroutineContext + Job())
            playback(scope = first).play(list, startIndex = 3, shuffle = true, source = "PLAYLIST:p")
            runCurrent()
            assertEquals(40, player.ids.size)
            assertTrue(kept.endsWith("\nPLAYLIST:p"), "the source of a queue that is still shuffled is kept: '$kept'")
            first.cancel()

            val second = CoroutineScope(backgroundScope.coroutineContext + Job())
            playback(scope = second).resume()
            runCurrent()
            assertEquals(1, reads)
            player.toggleShuffle()
            runCurrent()
            assertEquals(yt(0..39), player.ids)
            assertEquals("", kept)
            second.cancel()
        }

    /** Once in order the queue needs nothing more from its source: the next run of the app does not read it. */
    @Test
    fun aQueuePutBackInOrderIsNotReadAgainAtTheNextStart() =
        runTest {
            list = tracks(0..39)
            playback().play(list, startIndex = 3, shuffle = true, source = "PLAYLIST:p")
            runCurrent()
            player.toggleShuffle()
            runCurrent()
            assertEquals(yt(0..39), player.ids)
            assertEquals("", kept)
        }
}
