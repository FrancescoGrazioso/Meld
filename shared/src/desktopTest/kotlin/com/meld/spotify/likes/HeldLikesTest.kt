package com.meld.spotify.likes

import com.meld.spotify.playback.ytSong
import com.metrolist.shared.api.SongVote
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Over upstream's real like state: what its reads of YouTube do to the likes Meld keeps off YouTube. */
class HeldLikesTest {
    private fun song(number: Int) = ytSong("yt$number", "Song $number")

    private fun withLikes(block: (Settings) -> Unit) =
        runBlocking {
            val previous = Settings.sharedOverrideForTest()
            val settings = Settings(MapSettings())
            Settings.replaceSharedForTest(settings)
            try {
                SongLikeState.awaitPersistence()
                SongLikeState.refreshFromSettings()
                SongLikeState.replaceLikesFromRemote(emptyList())
                block(settings)
            } finally {
                SongLikeState.awaitPersistence()
                Settings.replaceSharedForTest(previous)
                if (previous != null) SongLikeState.refreshFromSettings()
            }
        }

    @Test
    fun aLikeKeptOffYouTubeSurvivesWhatYouTubeSaysAndIsNeverQueuedForIt() =
        withLikes { settings ->
            // Liked on YouTube Music the usual way.
            SongLikeState.toggleLike(song(1))
            assertTrue("yt1" in settings.pendingSongVotesJson)

            settings.meldLikesToYouTube = false
            SongLikeState.toggleLike(song(2))
            SongLikeState.captureLikeImporter()(listOf(song(3)))
            assertEquals(setOf("yt2", "yt3"), HeldLikes.likes.keys)
            assertFalse("yt2" in settings.pendingSongVotesJson)
            assertFalse("yt3" in settings.pendingSongVotesJson)

            // YouTube answers with what it has: yt1 and a like made elsewhere. The held ones are still liked.
            SongLikeState.replaceLikesFromRemote(listOf(song(9), song(1)))
            assertEquals(setOf("yt1", "yt2", "yt3", "yt9"), SongLikeState.likedSongIds.value)

            // Playing a held song, YouTube reports no like for it: that is not an un-like.
            SongLikeState.reconcileRemoteVotes(mapOf("yt2" to SongVote.INDIFFERENT), SongLikeState.voteObservationRevision())
            assertTrue(SongLikeState.isLiked("yt2"))

            // Taken back by the user: gone, and nothing is sent, as YouTube never had it.
            SongLikeState.toggleLike(song(2))
            assertFalse(SongLikeState.isLiked("yt2"))
            assertEquals(setOf("yt3"), HeldLikes.likes.keys)
            assertFalse("yt2" in settings.pendingSongVotesJson)

            // Un-liking a song YouTube has is sent in either mode, or it would be back at the next read.
            SongLikeState.toggleLike(song(9))
            assertTrue("yt9" in settings.pendingSongVotesJson)
        }

    @Test
    fun aHeldLikeThatYouTubeTurnsOutToHaveIsYouTubesOwnAndTheSwitchSendsNothingLater() =
        withLikes { settings ->
            settings.meldLikesToYouTube = false
            SongLikeState.toggleLike(song(1))
            SongLikeState.toggleLike(song(2))

            // The user liked yt1 on YouTube Music itself in the meantime.
            SongLikeState.replaceLikesFromRemote(listOf(song(1)))
            assertEquals(setOf("yt2"), HeldLikes.likes.keys)
            assertEquals(setOf("yt1", "yt2"), SongLikeState.likedSongIds.value)

            // Sending likes again concerns the likes made from now on.
            settings.meldLikesToYouTube = true
            SongLikeState.toggleLike(song(3))
            assertTrue("yt3" in settings.pendingSongVotesJson)
            assertFalse("yt2" in settings.pendingSongVotesJson)
            assertEquals(setOf("yt2"), HeldLikes.likes.keys)
        }

    @Test
    fun heldLikesArePlacedByTheirDateWhereverTheListHasThem() {
        // Upstream puts them on top at every read of YouTube; h1 was liked long before y2 and y1.
        val recency = listOf("h2", "h1", "y2", "a1", "y1")
        val data =
            SpotifyLikeOrderData(mapOf("a1" to 500L), mapOf("a1" to LikeOrigin.ANCHOR))
                .withHeld(mapOf("h1" to 100L, "h2" to 900L))
        assertEquals(listOf("y2", "h2", "a1", "y1", "h1"), orderLikes(recency, data))
        // Spotify's date wins over the moment Meld held the like.
        assertEquals(700L, SpotifyLikeOrderData(mapOf("h1" to 700L)).withHeld(mapOf("h1" to 100L)).dates["h1"])
    }
}
