package com.meld.android.local

import androidx.media3.extractor.DefaultExtractorsFactory
import com.meld.local.LOCAL_SONG_PREFIX
import com.metrolist.android.playback.CachedAudioExtractorsFactory
import com.metrolist.android.playback.audioExtractorsFactory
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.CACHED_AUDIO_PROFILE_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class LocalFilePlaybackTest {
    private fun song(id: String) = SongItem(id = id, title = "Song", thumbnail = null, artists = emptyList(), album = null)

    @Test
    fun aFileOfTheDeviceIsNotCheckedAgainstTheLengthInItsHeader() {
        val resource = localFileResource(song("${LOCAL_SONG_PREFIX}41"))

        assertNotNull(resource)
        // Still kept out of the audio cache, as a downloaded song is.
        assertEquals(CACHED_AUDIO_PROFILE_ID, resource!!.profileId)
        assertTrue(resource.isLocalFile())
        assertTrue(resource.audioExtractorsFactory() is DefaultExtractorsFactory)
    }

    @Test
    fun aDownloadedSongIsStillChecked() {
        val download = localFileResource(song("${LOCAL_SONG_PREFIX}41"))!!.copy(videoId = "dQw4w9WgXcQ", url = "file:///cache/song")

        assertFalse(download.isLocalFile())
        assertTrue(download.audioExtractorsFactory() is CachedAudioExtractorsFactory)
    }

    @Test
    fun aSongThatIsNotAFileOfTheDeviceHasNoLocalResource() {
        assertNull(localFileResource(song("dQw4w9WgXcQ")))
    }

    @Test
    fun aVideoFileIsOpenedAsAVideoAndASongFileAsASong() {
        assertEquals("content://media/external/audio/media/41", localFileResource(song("${LOCAL_SONG_PREFIX}41"))!!.url)
        // The songs Meld kept before the rewrite, and before videos were listed, are still song files.
        assertEquals("content://media/external/audio/media/41", localFileResource(song("local:41"))!!.url)

        val video = localFileResource(song("${LOCAL_SONG_PREFIX}${VIDEO_NUMBER_BASE + 41}"))!!
        assertEquals("content://media/external/video/media/41", video.url)
        // Played like any other file of the device: for its sound, out of the audio cache, by the usual extractors.
        assertTrue(video.isLocalFile())
        assertEquals(CACHED_AUDIO_PROFILE_ID, video.profileId)
        assertTrue(video.audioExtractorsFactory() is DefaultExtractorsFactory)
    }

    @Test
    fun noFileOfADeviceIsNumberedWhereTheVideosAre() {
        // The collection numbers its files from one, by one: a device does not reach a million million of them.
        assertTrue(VIDEO_NUMBER_BASE > 1_000_000_000_000L)
        assertEquals("content://media/external/audio/media/${VIDEO_NUMBER_BASE - 1}", localFileAddress(VIDEO_NUMBER_BASE - 1).toString())
        assertEquals("content://media/external/video/media/0", localFileAddress(VIDEO_NUMBER_BASE).toString())
    }
}
