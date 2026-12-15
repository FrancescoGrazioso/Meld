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
}
