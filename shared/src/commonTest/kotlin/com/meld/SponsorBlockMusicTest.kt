package com.meld

import com.meld.spotify.playback.ytSong
import com.metrolist.shared.playback.sponsorblock.canSkipPodcastSegments
import com.metrolist.shared.playback.sponsorblock.parseSponsorBlockSegments
import com.metrolist.shared.playback.sponsorblock.sponsorBlockMusicCategories
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SponsorBlockMusicTest {
    private val song = ytSong("v1", "Song")

    @Test
    fun aSongIsSkippedInOnlyWhenTheUserAskedForSongsToo() {
        val settings = Settings(MapSettings())
        Settings.replaceSharedForTest(settings)
        try {
            assertFalse(canSkipPodcastSegments(song, enabled = true))
            settings.meldSponsorBlockMusic = true
            assertTrue(canSkipPodcastSegments(song, enabled = true))
            // The switch for songs adds to upstream's: without that one nothing is skipped.
            assertFalse(canSkipPodcastSegments(song, enabled = false))
            assertFalse(canSkipPodcastSegments(song.copy(isLocal = true), enabled = true))
        } finally {
            Settings.replaceSharedForTest(null)
        }
    }

    @Test
    fun theNonMusicPartsOfAMusicVideoAreSkippedInASongAndLeftInAPodcast() {
        val body =
            """[{"videoID":"v1","segments":[""" +
                """{"category":"music_offtopic","actionType":"skip","segment":[0.0,12.5]},""" +
                """{"category":"sponsor","actionType":"skip","segment":[60.0,70.0]}]}]"""
        assertEquals(listOf(0L to 12_500L, 60_000L to 70_000L), parseSponsorBlockSegments(body, "v1", sponsorBlockMusicCategories).map { it.startMs to it.endMs })
        assertEquals(listOf(60_000L to 70_000L), parseSponsorBlockSegments(body, "v1").map { it.startMs to it.endMs })
    }
}
