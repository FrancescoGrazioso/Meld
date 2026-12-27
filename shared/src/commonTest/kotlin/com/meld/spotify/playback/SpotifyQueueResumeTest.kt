package com.meld.spotify.playback

import com.meld.spotify.SpotifyTrack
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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A queue of a Spotify list the app was closed on, and the app started again: see [SpotifyQueuePlayback.resume]. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyQueueResumeTest {
    private val youtube = FakeYouTube()
    private val player = FakePlayer()
    private val matches = FakeMatchDao()

    /** What is kept between two runs of the app. */
    private var kept = ""

    /** What the list has when it is read again. */
    private var list: List<SpotifyTrack> = emptyList()
    private var then = emptyList<String>()
    private var reads = 0
    private var failingReads = 0

    private val memory =
        SpotifyQueueMemory(
            read = { kept },
            write = { kept = it },
            content = {
                reads++
                if (failingReads-- > 0) error("Spotify is unreachable")
                SpotifySourceContent(if (it == "PLAYLIST:p") list else emptyList(), then.map { id -> ytSong(id, id) })
            },
        )

    /** One run of the app: the player and what it restores are the same, the feeder is new. */
    private class Run(
        val playback: SpotifyQueuePlayback,
        private val scope: CoroutineScope,
    ) {
        fun close() = scope.cancel()
    }

    private fun TestScope.run(): Run {
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val resolver = SpotifyTrackResolver(matches, youtube::search, youtube::songsById, scope, { 0 })
        return Run(SpotifyQueuePlayback(resolver, player.target(scope), scope, Random(7), memory), scope)
    }

    private fun yt(range: IntRange) = range.map { "yt$it" }

    private fun TestScope.listen(songs: Int) =
        repeat(songs) {
            player.queue.getNext()
            runCurrent()
        }

    @Test
    fun aQueueInOrderGoesOnWhereItStopped() =
        runTest {
            list = tracks(0..39)
            val first = run()
            first.playback.play(list, startIndex = 5, source = "PLAYLIST:p")
            runCurrent()
            assertEquals(yt(0..15), player.ids)
            assertTrue(kept.endsWith("\nPLAYLIST:p"))
            first.close()

            // Closed with ten tracks ahead; in the next run nothing comes until the listener is near the end again.
            val second = run()
            second.playback.resume()
            runCurrent()
            assertEquals(yt(0..15), player.ids)
            assertTrue(spotifySourcePending())
            assertEquals(1, reads)

            listen(8)
            assertEquals(yt(0..25), player.ids)
            listen(30)
            assertEquals(yt(0..39), player.ids)
            assertFalse(spotifySourcePending())
            assertEquals("", kept)
        }

    @Test
    fun theTracksBeforeTheTappedOneStillGoInFront() =
        runTest {
            list = tracks(0..39)
            youtube.gate = kotlinx.coroutines.CompletableDeferred()
            youtube.ungated += listOf("Song 30", "Song 31")
            val first = run()
            first.playback.play(list, startIndex = 30, source = "PLAYLIST:p")
            runCurrent()
            // Closed while the neighbours were still being looked up.
            assertEquals(listOf("yt30"), player.ids)
            first.close()
            youtube.gate = null

            run().playback.resume()
            runCurrent()
            assertEquals(yt(0..39), player.ids)
            assertEquals("yt30", player.queue.currentItem()?.id)
            assertEquals("yt29", player.queue.getPrevious()?.id)
            assertEquals("", kept)
        }

    @Test
    fun aShuffledQueueTakesEveryTrackItDoesNotHave() =
        runTest {
            list = tracks(0..39)
            youtube.gate = kotlinx.coroutines.CompletableDeferred()
            youtube.ungated += "Song 12"
            val first = run()
            first.playback.play(list, startIndex = 12, shuffle = true, source = "PLAYLIST:p")
            runCurrent()
            assertEquals(listOf("yt12"), player.ids)
            first.close()
            youtube.gate = null

            run().playback.resume()
            runCurrent()
            assertEquals("yt12", player.ids.first())
            assertEquals(yt(0..39).sorted(), player.ids.sorted())
            // Still shuffled, the queue is not in the list's order: the list is kept in mind until it is.
            assertTrue(kept.endsWith("\nPLAYLIST:p"), "kept: '$kept'")
            player.toggleShuffle()
            runCurrent()
            assertEquals(yt(0..39), player.ids)
            assertEquals("", kept)
        }

    @Test
    fun aListThatGrewGivesItsNewTracksAndOneThatShrankOnlyWhatItStillHas() =
        runTest {
            list = tracks(0..11)
            val first = run()
            first.playback.play(list, source = "PLAYLIST:p")
            runCurrent()
            assertEquals(yt(0..10), player.ids)
            first.close()

            // Track 11 was removed on Spotify and three were added while the app was closed.
            list = tracks(0..10) + tracks(50..52)
            run().playback.resume()
            runCurrent()
            // As in the first run, the tracks ahead wait for the listener.
            assertEquals(yt(0..10), player.ids)
            listen(8)
            assertEquals(yt(0..10) + yt(50..52), player.ids)
        }

    @Test
    fun theSongsThatFollowAPlaylistAreQueuedOnce() =
        runTest {
            list = tracks(0..11)
            then = listOf("local_1", "local_2")
            val first = run()
            first.playback.play(list, then = listOf(ytSong("local_1", "local_1"), ytSong("local_2", "local_2")), source = "PLAYLIST:p")
            runCurrent()
            assertEquals(yt(0..10), player.ids)
            first.close()

            run().playback.resume()
            listen(8)
            assertEquals(yt(0..11) + then, player.ids)
            assertEquals("", kept)

            // A run after the source was finished finds nothing to go on with.
            run().playback.resume()
            runCurrent()
            assertEquals(yt(0..11) + then, player.ids)
            assertEquals(1, reads)
        }

    @Test
    fun anotherQueueIsLeftAlone() =
        runTest {
            list = tracks(0..39)
            val first = run()
            first.playback.play(list, source = "PLAYLIST:p")
            runCurrent()
            first.close()

            // The player comes back with something else: the user started it after the feeder was gone.
            player.queue.setQueue(listOf(ytSong("other", "Other")))
            run().playback.resume()
            runCurrent()
            assertEquals(listOf("other"), player.ids)
            assertEquals("", kept)
            assertEquals(0, reads)
            assertFalse(spotifySourcePending())
        }

    @Test
    fun theQueueIsWaitedForAndTheListAskedAgainWhileItFails() =
        runTest {
            list = tracks(0..39)
            val first = run()
            first.playback.play(list, source = "PLAYLIST:p")
            runCurrent()
            first.close()
            val restored = player.queue.items.value
            player.queue.setQueue(emptyList())

            // The app is up before the player has brought its queue back, and Spotify does not answer at first.
            failingReads = 2
            run().playback.resume()
            runCurrent()
            assertEquals(0, reads)
            player.queue.setQueue(restored, 9)
            runCurrent()
            assertEquals(1, reads)
            assertEquals(yt(0..10), player.ids)
            testScheduler.advanceTimeBy(2_000)
            runCurrent()
            testScheduler.advanceTimeBy(4_000)
            runCurrent()
            assertEquals(3, reads)
            // The listener was on the last but one of the queued tracks: the next ten follow at once.
            assertEquals(yt(0..20), player.ids)
        }

    @Test
    fun aQueueWithoutANameIsNotKept() =
        runTest {
            val first = run()
            first.playback.play(tracks(0..39), source = "PLAYLIST:p")
            runCurrent()
            assertTrue(kept.isNotEmpty())
            // A searched or sorted view, a search result: nothing that can be read again.
            first.playback.play(tracks(0..39))
            runCurrent()
            assertEquals("", kept)
        }

    @Test
    fun aListThatHasNoneOfTheQueuedSongsIsNotGoneOnWith() =
        runTest {
            list = tracks(0..39)
            val first = run()
            first.playback.play(list, source = "PLAYLIST:p")
            runCurrent()
            first.close()

            list = tracks(100..120)
            run().playback.resume()
            runCurrent()
            assertEquals(yt(0..10), player.ids)
            assertEquals("", kept)
            assertFalse(spotifySourcePending())
        }

    @Test
    fun whatIsLeftOfASource() {
        val source = tracks(0..9)
        val links = (0..9).associate { "sp$it" to "yt$it" } + ("sp4" to null)

        fun left(
            queued: List<String>,
            shuffled: Boolean = false,
        ) = remainderOf(source, queued, links, shuffled)?.let { it.before.map(SpotifyTrack::id) to it.after.map(SpotifyTrack::id) }

        // In the list's order: what is before the first queued song goes in front, what is after the last follows.
        assertEquals(listOf("sp0", "sp1") to listOf("sp7", "sp8", "sp9"), left(listOf("yt2", "yt3", "yt5", "yt6")))
        // Songs that are not of the source, a recommendation or a song added by hand, do not count.
        assertEquals(emptyList<String>() to listOf("sp2", "sp3", "sp4", "sp5", "sp6", "sp7", "sp8", "sp9"), left(listOf("yt0", "other", "yt1")))
        // Any other order, and a shuffled queue: every track the queue does not have, the unmatched ones too.
        assertEquals(emptyList<String>() to listOf("sp0", "sp1", "sp4", "sp5", "sp8", "sp9"), left(listOf("yt6", "yt2", "yt7", "yt3")))
        assertEquals(emptyList<String>() to listOf("sp2", "sp3", "sp4", "sp5", "sp6", "sp7", "sp8", "sp9"), left(listOf("yt0", "yt1"), shuffled = true))
        assertNull(left(listOf("other")))
        assertNull(left(emptyList()))
    }
}
