package com.meld.spotify.library

import com.meld.spotify.SpotifyError
import com.meld.spotify.playback.FakeMatchDao
import com.meld.spotify.playback.FakeYouTube
import com.meld.spotify.playback.SpotifyTrackResolver
import com.meld.spotify.playback.tracks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyToPlaylistTest {
    private val youtube = FakeYouTube()

    private var scope: CoroutineScope? = null

    // A scope of the test, not its background one: what runs there is what advanceUntilIdle waits for.
    private fun TestScope.lists(): SpotifyToPlaylist {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scope = it }
        return SpotifyToPlaylist(SpotifyTrackResolver(FakeMatchDao(), youtube::search, youtube::songsById, scope, { 0 }), scope)
    }

    @AfterTest
    fun stop() {
        scope?.cancel()
    }

    @Test
    fun aListWhoseTracksAllHaveASongIsHandedOverAsItsSongsInOrder() =
        runTest {
            val lists = lists()
            assertNull(lists.state.value)
            // One track is in the list twice: its song goes in once.
            lists.open("Road trip") { tracks(1..12) + tracks(3..3) }
            assertEquals(SpotifyToPlaylistState("Road trip"), lists.state.value)
            advanceUntilIdle()

            val state = lists.state.value!!
            assertEquals(12 to 12, state.done to state.total)
            assertEquals((1..12).map { "yt$it" }, state.songs?.map { it.id })
            assertEquals(0, state.missing)
            assertTrue(state.complete)

            // Taken, the songs are the caller's and the list is done with.
            assertEquals(12, lists.take()?.size)
            assertNull(lists.state.value)
            assertNull(lists.take())
        }

    @Test
    fun tracksWithoutASongAreCountedAndTheUserIsToldBeforeGoingOn() =
        runTest {
            youtube.missing += "Song 2"
            youtube.failing += "Song 3"
            val lists = lists()
            lists.open("Mix") { tracks(1..4) }
            advanceUntilIdle()

            val state = lists.state.value!!
            assertEquals(listOf("yt1", "yt4"), state.songs?.map { it.id })
            assertEquals(1 to 1, state.notFound to state.unreachable)
            assertEquals(2, state.missing)
            // Not complete: the dialog stays to say what is left out.
            assertEquals(false, state.complete)
            assertEquals(listOf("yt1", "yt4"), lists.take()?.map { it.id })
        }

    @Test
    fun aListWithNoSongAtAllIsNotComplete() =
        runTest {
            youtube.missing += "Song 1"
            val lists = lists()
            lists.open("Rare") { tracks(1..1) }
            advanceUntilIdle()
            assertEquals(emptyList(), lists.state.value?.songs)
            assertEquals(false, lists.state.value?.complete)
        }

    @Test
    fun aListSpotifyDoesNotGiveIsAnErrorToShow() =
        runTest {
            val lists = lists()
            lists.open("Gone") { throw SpotifyError.NotLoggedIn() }
            advanceUntilIdle()
            assertIs<SpotifyError.NotLoggedIn>(lists.state.value?.error)
            assertNull(lists.state.value?.songs)
            assertNull(lists.take())
        }

    @Test
    fun closingHalfWayDropsTheListAndWhatItStillHadToSay() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            youtube.gate = gate
            val lists = lists()
            lists.open("Long") { tracks(1..30) }
            advanceUntilIdle()
            assertEquals(0 to 30, lists.state.value?.let { it.done to it.total })

            lists.close()
            assertNull(lists.state.value)
            gate.complete(Unit)
            advanceUntilIdle()
            assertNull(lists.state.value)
        }

    @Test
    fun openingAnotherListDropsTheOneInHand() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            youtube.gate = gate
            val lists = lists()
            lists.open("First") { tracks(1..20) }
            advanceUntilIdle()
            // The second list is of songs that are not held back.
            youtube.ungated += (21..23).map { "Song $it" }
            lists.open("Second") { tracks(21..23) }
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            val state = lists.state.value!!
            assertEquals("Second", state.title)
            assertEquals(listOf("yt21", "yt22", "yt23"), state.songs?.map { it.id })
            assertEquals(3, state.total)
        }
}
