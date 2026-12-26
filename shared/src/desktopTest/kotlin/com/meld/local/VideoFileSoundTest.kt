package com.meld.local

import com.metrolist.shared.playback.ffmpeg.AudioDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A video file listed among the local files is played for its sound. The desktop player opens a file by its
 * path with this decoder and never asks it for the picture: what it has to give is the whole of the sound.
 */
class VideoFileSoundTest {
    @Test
    fun theSoundOfAVideoFileIsDecodedInFullWithoutItsPicture() {
        // H.264 video with AAC sound, 32 seconds: the kind of file a saved music video is.
        val file = Files.createTempFile("meld-video", ".mp4")
        try {
            javaClass.getResourceAsStream("/ffmpeg/canvas-source.mp4")!!.use { Files.write(file, it.readBytes()) }
            val decoder = AudioDecoder(file.toString())
            try {
                assertTrue(decoder.sampleRate > 0, "no sound stream found in the video file")
                var samples = 0L
                while (true) {
                    val pcm = decoder.readPCMFrame() ?: break
                    assertEquals(0, pcm.size % (Short.SIZE_BYTES * decoder.audioChannels))
                    samples += ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().remaining()
                    assertTrue(samples < decoder.sampleRate * 40L * decoder.audioChannels, "the video file's sound did not end")
                }
                val seconds = samples.toDouble() / (decoder.sampleRate * decoder.audioChannels)
                assertTrue(abs(seconds - 32.0) < 0.5, "decoded $seconds seconds of sound instead of 32")
            } finally {
                decoder.close()
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }
}
