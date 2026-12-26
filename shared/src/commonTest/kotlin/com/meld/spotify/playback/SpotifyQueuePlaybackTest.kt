package com.meld.spotify.playback

import com.meld.spotify.SpotifyNotice
import com.meld.spotify.SpotifyNotices
import com.meld.spotify.SpotifyTrack
import com.metrolist.shared.playback.MusicQueue
import com.metrolist.shared.playback.QUEUE_SOURCE_AUTO_MIX
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyQueuePlaybackTest {
    private val youtube = FakeYouTube()
    private val player = FakePlayer()

    private fun TestScope.playback(): SpotifyQueuePlayback {
        val resolver = SpotifyTrackResolver(FakeMatchDao(), youtube::search, youtube::songsById, backgroundScope, { 0 })
        return SpotifyQueuePlayback(resolver, player.target(backgroundScope), backgroundScope, Random(7))
    }

    private fun yt(range: IntRange) = range.map { "yt$it" }

    private fun List<SpotifyTrack>.ids() = map { it.id }

    @Test
    fun tappedTrackStartsBeforeItsNeighboursAreResolved() =
        runTest {
            youtube.gate = CompletableDeferred()
            youtube.ungated += "Song 5"
            playback().play(tracks(0..29), startIndex = 5, title = "Mix")
            runCurrent()
            assertEquals(listOf("yt5"), player.ids)
            assertEquals(listOf<String?>("Mix"), player.titles)

            youtube.gate?.complete(Unit)
            runCurrent()
            // One window ahead of the listener and no further, and everything before the tapped track.
            assertEquals(yt(0..15), player.ids)
            assertEquals("yt5", player.queue.currentItem()?.id)
            assertEquals(16, youtube.calls.size)
        }

    @Test
    fun startingInTheMiddleQueuesTheWholeSourceAroundTheTappedTrack() =
        runTest {
            playback().play(tracks(0..27), startIndex = 20)
            runCurrent()
            assertEquals(yt(0..27), player.ids)
            assertEquals("yt20", player.queue.currentItem()?.id)
            assertEquals("yt19", player.queue.getPrevious()?.id)
            assertFalse(spotifySourcePending())
        }

    @Test
    fun earlierAndLaterTracksLandBeforeAContinuationThatIsAlreadyThere() =
        runTest {
            youtube.gate = CompletableDeferred()
            youtube.ungated += "Song 14"
            playback().play(tracks(0..27), startIndex = 14)
            runCurrent()
            assertEquals(listOf("yt14"), player.ids)
            player.continuation(listOf("mix0", "mix1"), force = true)

            youtube.gate?.complete(Unit)
            runCurrent()
            assertEquals(yt(0..24) + listOf("mix0", "mix1"), player.ids)

            repeat(7) { player.queue.getNext() }
            runCurrent()
            assertEquals(yt(0..27) + listOf("mix0", "mix1"), player.ids)
            assertEquals("yt21", player.queue.currentItem()?.id)
        }

    @Test
    fun continuationWaitsUntilTheWholeSourceIsQueued() =
        runTest {
            playback().play(tracks(0..27))
            runCurrent()
            assertEquals(yt(0..10), player.ids)
            assertTrue(spotifySourcePending())
            assertFalse(player.continuation(listOf("mix0")))

            repeat(17) {
                player.queue.getNext()
                runCurrent()
            }
            assertEquals(yt(0..27), player.ids)
            assertFalse(spotifySourcePending())
            assertTrue(player.continuation(listOf("mix0")))
            assertEquals(yt(0..27) + "mix0", player.ids)
        }

    @Test
    fun sourceOfAReplacedQueueNoLongerHoldsContinuationBack() =
        runTest {
            playback().play(tracks(0..27))
            runCurrent()
            assertTrue(spotifySourcePending())

            player.queue.setQueue(listOf(ytSong("other", "Other")))
            assertFalse(spotifySourcePending())
        }

    @Test
    fun legacyShuffleNeverMixesContinuationIntoTheSource() = runTest { shuffleIsToggledWhileTheSourceLoads(legacy = true) }

    @Test
    fun shuffleNeverMixesContinuationIntoTheSource() = runTest { shuffleIsToggledWhileTheSourceLoads(legacy = false) }

    /** The reported case: 28 tracks, the queue's shuffle button pressed on and off, continuation offered all along. */
    private fun TestScope.shuffleIsToggledWhileTheSourceLoads(legacy: Boolean) {
        player.legacyShuffle = legacy
        playback().play(tracks(0..27), startIndex = 6)
        runCurrent()
        var step = 0

        fun advance() {
            if (step % 3 == 0) {
                player.toggleShuffle()
                runCurrent()
            }
            player.continuation(listOf("mix$step"))
            player.queue.getNext()
            runCurrent()
            assertTrue(player.recommendationsAreLast, "step $step: ${player.ids}")
            step++
        }
        while (spotifySourcePending() && step < 200) advance()
        assertFalse(spotifySourcePending())
        repeat(8) { advance() }

        assertEquals(yt(0..27).sorted(), player.ids.filter { it.startsWith("yt") }.sorted())
        assertTrue(player.ids.count { it.startsWith("mix") } >= 8)
    }

    @Test
    fun legacyShuffleKeepsRecommendationsAfterTheQueuedTracks() {
        val recommendations = (0..9).map { ytSong("mix$it", "Mix $it").copy(queueSourceTitle = QUEUE_SOURCE_AUTO_MIX) }
        val songs = (0..9).map { ytSong("yt$it", "Song $it") } + recommendations
        val queue = MusicQueue().apply { setQueue(songs, 3) }
        repeat(3) {
            queue.toggleShuffle(legacyShuffle = true)
            assertEquals("yt3", queue.currentItem()?.id)
            assertEquals(
                yt(0..9).toSet(),
                queue.items.value
                    .take(10)
                    .map { it.id }
                    .toSet(),
            )
            assertEquals(recommendations, queue.items.value.drop(10))

            queue.toggleShuffle(legacyShuffle = true)
            assertEquals(songs, queue.items.value)
        }
    }

    @Test
    fun queueIsRefilledAsTheListenerAdvances() =
        runTest {
            playback().play(tracks(0..29))
            runCurrent()
            assertEquals(yt(0..10), player.ids)

            repeat(6) { player.queue.getNext() }
            runCurrent()
            assertEquals(yt(0..10), player.ids)

            player.queue.getNext()
            runCurrent()
            assertEquals(yt(0..20), player.ids)
        }

    @Test
    fun moreIsAskedOnlyWhenTheQueueRunsLow() =
        runTest {
            val pages = ArrayDeque(listOf(tracks(13..18), null))
            var asked = 0
            playback().play(tracks(0..12)) {
                asked++
                pages.removeFirst()
            }
            runCurrent()
            assertEquals(yt(0..10), player.ids)
            assertEquals(0, asked)

            repeat(7) { player.queue.getNext() }
            runCurrent()
            assertEquals(yt(0..12), player.ids)
            assertEquals(0, asked)

            repeat(2) { player.queue.getNext() }
            runCurrent()
            assertEquals(yt(0..18), player.ids)
            assertEquals(1, asked)

            repeat(6) { player.queue.getNext() }
            runCurrent()
            assertEquals(yt(0..18), player.ids)
            assertEquals(2, asked)
        }

    @Test
    fun newerRequestCancelsTheOlderOne() =
        runTest {
            youtube.gate = CompletableDeferred()
            val playback = playback()
            playback.play(tracks(0..9), title = "Old")
            runCurrent()
            playback.play(tracks(100..109), title = "New")
            runCurrent()

            youtube.gate?.complete(Unit)
            runCurrent()
            assertEquals(yt(100..109), player.ids)
            assertEquals(listOf<String?>("New"), player.titles)
            assertEquals("New", playback.summary.value.title)
        }

    @Test
    fun requestStillResolvingDoesNotReplaceAQueueStartedMeanwhile() =
        runTest {
            player.queue.setQueue(listOf(ytSong("before", "Before")))
            youtube.gate = CompletableDeferred()
            playback().play(tracks(0..9))
            runCurrent()

            player.queue.setQueue(listOf(ytSong("other", "Other")))
            youtube.gate?.complete(Unit)
            runCurrent()
            assertEquals(listOf("other"), player.ids)
        }

    @Test
    fun feedingStopsWhenAnotherQueueReplacesThisOne() =
        runTest {
            var asked = 0
            playback().play(tracks(0..11)) {
                asked++
                tracks(12..20)
            }
            runCurrent()
            assertEquals(yt(0..10), player.ids)

            player.queue.setQueue(listOf(ytSong("yt0", "Song 0"), ytSong("other", "Other")))
            runCurrent()
            assertEquals(listOf("yt0", "other"), player.ids)
            assertEquals(0, asked)
        }

    @Test
    fun shufflePlaysEveryTrackOnceBeforeAnyContinuationAndNeverMovesQueuedTracks() =
        runTest {
            playback().play(tracks(0..29), startIndex = 3, shuffle = true)
            runCurrent()
            assertEquals("yt3", player.ids.first())
            assertTrue(player.queue.isShuffled)

            val played = mutableListOf("yt3")
            var queued = player.ids
            repeat(29) { step ->
                player.continuation(listOf("mix$step"))
                player.queue.getNext()
                runCurrent()
                played += player.queue.currentItem()!!.id
                assertEquals(queued, player.ids.take(queued.size))
                queued = player.ids
            }
            assertEquals(yt(0..29).toSet(), played.toSet())
            assertEquals(30, played.size)
            assertNotEquals(listOf("yt3") + (yt(0..29) - "yt3"), played)
            assertTrue(player.ids.any { it.startsWith("mix") })
        }

    @Test
    fun shuffleSwitchedOnInTheQueueDrawsTheRestOfTheSourceAtRandom() =
        runTest {
            playback().play(tracks(0..39), startIndex = 5)
            runCurrent()
            assertEquals(yt(0..15), player.ids)

            player.toggleShuffle()
            val played = mutableListOf(player.queue.currentItem()!!.id)
            repeat(39) {
                player.queue.getNext()
                runCurrent()
                played += player.queue.currentItem()!!.id
            }
            assertEquals(yt(0..39).toSet(), played.toSet())
            assertEquals(40, played.size)
            assertNotEquals(yt(16..39), player.ids.drop(16))
        }

    /**
     * Issue 399: a long list is playing in order from one of its first tracks, and the listener switches shuffle
     * on in the player. The tracks drawn from the rest of the list must not all wait behind the neighbours of the
     * tapped track, which were queued before.
     */
    @Test
    fun shuffleSwitchedOnInTheQueueMixesTheRestWithTheTracksAlreadyQueued() =
        runTest {
            playback().play(tracks(0..199), startIndex = 5)
            runCurrent()
            assertEquals(yt(0..15), player.ids)
            val neighbours = yt(0..15).toSet()

            player.toggleShuffle()
            runCurrent()
            assertEquals(200, player.ids.size)
            assertEquals(yt(0..199).toSet(), player.ids.toSet())
            // The player's shuffle brings the track that is playing to the front: all the others are still to play.
            assertEquals("yt5", player.queue.currentItem()?.id)
            val upcoming = player.ids.drop(player.queue.currentIndex.value + 1)
            assertEquals(199, upcoming.size)
            val nearInTheNextTwenty = upcoming.take(20).count { it in neighbours }
            assertTrue(nearInTheNextTwenty <= 8, "$nearInTheNextTwenty of the next twenty tracks are the tapped track's neighbours: ${upcoming.take(20)}")
            // The neighbours are spread over the whole queue, not kept in front of it.
            assertTrue(upcoming.drop(100).any { it in neighbours }, "no neighbour in the second half of the queue")
        }

    /** A list shuffled from its start is queued at once in the order it will play: nothing is moved afterwards. */
    @Test
    fun aListShuffledFromTheStartIsNeverReordered() =
        runTest {
            var reorders = 0
            val counting = FakePlayer()
            val resolver = SpotifyTrackResolver(FakeMatchDao(), youtube::search, youtube::songsById, backgroundScope, { 0 })
            val target = counting.target(backgroundScope)
            val watched =
                object : SpotifyQueueTarget by target {
                    override fun reorder(entryKeys: List<Long>): Boolean {
                        reorders++
                        return target.reorder(entryKeys)
                    }
                }
            SpotifyQueuePlayback(resolver, watched, backgroundScope, Random(7)).play(tracks(0..99), startIndex = 3, shuffle = true)
            runCurrent()
            assertEquals(100, counting.ids.size)
            assertEquals(0, reorders)
        }

    @Test
    fun pagesJoinTheShuffledSource() =
        runTest {
            val pages = ArrayDeque(listOf(tracks(1..20), null))
            playback().play(tracks(0..0), shuffle = true) { pages.removeFirst() }
            runCurrent()
            assertEquals(21, player.ids.size)
            assertNotEquals(yt(0..20), player.ids)
        }

    @Test
    fun theListenerIsToldWhenTheTrackTheyAskedForIsNotOnYouTubeMusic() =
        runTest {
            val notices = mutableListOf<SpotifyNotice>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { SpotifyNotices.events.collect { notices += it } }
            youtube.missing += listOf("Song 3", "Song 5")
            val playback = playback()

            // The track tapped has no match: the next one plays in its place, and that is said.
            playback.play(tracks(0..9), startIndex = 3)
            runCurrent()
            assertEquals("yt4", player.queue.currentItem()?.id)
            assertEquals(listOf(SpotifyNotice.NO_MATCH), notices)

            // A track further on that is passed over is not news: the list marks it.
            notices.clear()
            playback.play(tracks(0..9), startIndex = 4)
            runCurrent()
            assertEquals("yt4", player.queue.currentItem()?.id)
            assertEquals(emptyList(), notices)
        }

    @Test
    fun unmatchedTracksAreSkippedAndCounted() =
        runTest {
            youtube.missing += listOf("Song 0", "Song 2")
            youtube.failing += "Song 4"
            youtube.results["Song 5"] = listOf(ytSong("live", "Song 5 (Live)"))
            val playback = playback()
            playback.play(tracks(0..6), title = "Mix")
            testScheduler.advanceTimeBy(2_000)
            runCurrent()

            assertEquals(listOf("yt1", "yt3", "live", "yt6"), player.ids)
            val summary = playback.summary.value
            assertEquals(listOf("sp0", "sp2"), summary.unavailable.ids())
            assertEquals(listOf("sp4"), summary.failed.ids())
            assertEquals(listOf("sp5"), summary.lowConfidence.ids())
        }

    @Test
    fun unreachableYoutubeStopsInsteadOfBurningThroughTheSource() =
        runTest {
            youtube.failing += (0..29).map { "Song $it" }
            val playback = playback()
            playback.play(tracks(0..29))
            testScheduler.advanceTimeBy(60_000)
            runCurrent()

            assertTrue(player.ids.isEmpty())
            val summary = playback.summary.value
            assertEquals(listOf("sp0"), summary.failed.ids())
        }

    @Test
    fun failedPageIsAskedAgainAndDoesNotEndTheSource() =
        runTest {
            var asked = 0
            val playback = playback()
            playback.play(tracks(0..1)) {
                when (++asked) {
                    1, 2 -> error("Spotify is unreachable")
                    3 -> tracks(2..3)
                    else -> null
                }
            }
            runCurrent()
            assertEquals(yt(0..1), player.ids)
            assertEquals(1, asked)
            assertTrue(spotifySourcePending())

            testScheduler.advanceTimeBy(2_000)
            runCurrent()
            assertEquals(2, asked)
            testScheduler.advanceTimeBy(4_000)
            runCurrent()
            assertEquals(yt(0..3), player.ids)
            assertEquals(4, asked)
            assertFalse(spotifySourcePending())
            assertNull(playback.summary.value.error)
        }

    @Test
    fun playNextAndAddToQueueResolveThenDelegate() =
        runTest {
            youtube.missing += "Song 21"
            val playback = playback()
            playback.play(tracks(0..1))
            runCurrent()

            playback.addToQueue(tracks(20..22))
            playback.playNext(tracks(30..31))
            runCurrent()
            // What the listener adds is the player's to place: by default before the rest of the queue, behind
            // what they asked to play next.
            assertEquals(listOf("yt0", "yt30", "yt31", "yt20", "yt22", "yt1"), player.ids)
            val summary = playback.summary.value
            assertEquals(listOf("sp21"), summary.unavailable.ids())
        }

    @Test
    fun whatTheListenerAddsGoesBehindTheQueueWhenTheySetItSo() =
        runTest {
            player.addsBeforeUpcoming = false
            val playback = playback()
            playback.play(tracks(0..1))
            runCurrent()

            playback.addToQueue(tracks(20..21))
            runCurrent()
            assertEquals(listOf("yt0", "yt1", "yt20", "yt21"), player.ids)
        }

    /** The setting is for what the listener adds: a source keeps feeding its queue in order with it on. */
    @Test
    fun aSourceFeedsItsQueueInOrderWhateverTheListenersSettingForAddedSongs() =
        listOf(true, false).forEach { before ->
            runTest {
                val player = FakePlayer().apply { addsBeforeUpcoming = before }
                val resolver = SpotifyTrackResolver(FakeMatchDao(), youtube::search, youtube::songsById, backgroundScope, { 0 })
                val playback = SpotifyQueuePlayback(resolver, player.target(backgroundScope), backgroundScope, Random(7))
                playback.play(tracks(0..29))
                runCurrent()
                assertEquals(yt(0..10), player.ids, "before=$before")
                repeat(8) { player.queue.next() }
                runCurrent()
                assertEquals(yt(0..20), player.ids, "before=$before")
                assertTrue(player.queue.items.value.all { it.queueSourceTitle.isSpotifyQueueSource() }, "every song keeps the source's tag")
            }
        }
}
