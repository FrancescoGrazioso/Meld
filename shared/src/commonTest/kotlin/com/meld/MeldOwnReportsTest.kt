package com.meld

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What is Meld's to report to Sentry, and what is the app under it's. */
class MeldOwnReportsTest {
    private fun melds(
        vararg frames: Pair<String, String>,
        tags: Map<String, String> = emptyMap(),
    ) = isMeldsToReport(tags::get, frames.asSequence())

    private val coroutine = "kotlinx.coroutines.DispatchedTask" to "run"

    @Test
    fun aCrashOfTheAppUnderMeldIsNotMelds() {
        assertFalse(
            melds(
                "android.database.CursorWindow" to "getString",
                "com.metrolist.shared.db.daos.SongDao_Impl" to "songMetadataValues",
                coroutine,
            ),
        )
    }

    @Test
    fun aCrashWithMeldOnTheStackIsMelds() {
        assertTrue(
            melds(
                "kotlinx.serialization.json.Json" to "decodeFromString",
                "com.meld.spotify.SpotifyWebClient" to "fetchAccessToken",
                coroutine,
            ),
        )
    }

    @Test
    fun aLambdaOfMeldMergedIntoAnotherClassIsStillMelds() {
        // The shape Android's release build gives a merged lambda: the class is someone else's, the method
        // name keeps the owner. The second is the same shape with a lambda of the app under Meld.
        val merged = "com.metrolist.shared.db.daos.SpeedDialDao_Impl\$getAll\$1"
        assertTrue(melds(merged to "invokeSuspend\$com\$meld\$spotify\$likes\$SpotifyLikeSync\$sync\$1"))
        assertFalse(melds(merged to "invokeSuspend\$com\$metrolist\$shared\$db\$daos\$DatabaseDao_Impl\$songMetadataValues\$1"))
    }

    @Test
    fun aPackageThatOnlyStartsLikeMeldsIsNotMelds() {
        assertFalse(melds("com.meldonium.Player" to "play"))
    }

    @Test
    fun aProblemMeldHandledAndReportedIsMeldsWhateverItsStack() {
        assertTrue(melds(coroutine, tags = mapOf("meld.handled" to "true")))
    }

    @Test
    fun aHangIsMeldsOnlyWithMeldOnTheStack() {
        assertFalse(melds("android.os.MessageQueue" to "nativePollOnce", "com.metrolist.android.MainActivity" to "onCreate"))
        assertTrue(melds("android.os.MessageQueue" to "nativePollOnce", "com.meld.spotify.ui.SpotifyTracksContentKt" to "SpotifyTracksContent"))
    }

    @Test
    fun aPlaybackErrorIsMeldsOnlyForASongStillUnderASpotifyId() {
        val playback = "androidx.media3.exoplayer.ExoPlayerImplInternal" to "handleMessage"
        assertFalse(melds(playback, tags = mapOf("error.domain" to "playback", "playback.video_id" to "dQw4w9WgXcQ")))
        assertTrue(melds(playback, tags = mapOf("error.domain" to "playback", "playback.video_id" to "spotify:track:4uLU6hMCjMI75M1A2tKUQC")))
    }

    @Test
    fun aReportWithNoStackAndNoTagIsNotMelds() {
        assertFalse(melds())
    }
}
