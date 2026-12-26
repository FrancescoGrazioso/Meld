package com.meld.desktop.local

import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A silent WAV file of [seconds], small enough to write in a test: one channel, eight bits, 8 kHz. */
private fun wav(seconds: Int): ByteArray {
    val rate = 8_000
    val samples = seconds * rate
    return ByteBuffer
        .allocate(44 + samples)
        .order(ByteOrder.LITTLE_ENDIAN)
        .apply {
            put("RIFF".toByteArray())
            putInt(36 + samples)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(rate)
            putInt(rate)
            putShort(1)
            putShort(8)
            put("data".toByteArray())
            putInt(samples)
            put(ByteArray(samples) { 0x80.toByte() })
        }.array()
}

class DesktopLocalFilesTest {
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    private fun inMusicFolder(test: (Path) -> Unit) {
        val folder = Files.createTempDirectory("meld-local-files")
        try {
            test(folder)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun theSongFilesOfTheFolderAreReadWithTheirLengthAndNamedByTheFileWhereTheyHaveNoTags() =
        inMusicFolder { folder ->
            folder.resolve("album").createDirectories()
            folder.resolve("album/A Song.wav").writeBytes(wav(21))
            // Too short to be a song, and not a song at all.
            folder.resolve("beep.wav").writeBytes(wav(3))
            folder.resolve("notes.txt").writeText("not music")
            folder.resolve("cover.jpg").writeBytes(ByteArray(10))

            val files = DesktopLocalFiles { listOf(folder, folder.resolve("missing")) }
            val tracks = runBlocking { files.tracks() }

            val song = tracks.single()
            assertEquals("A Song", song.title)
            assertTrue(song.durationMs in 20_500..21_500, "read ${song.durationMs} ms")
            assertNull(song.artist)
            assertTrue(song.id >= 0)

            // The player finds the file by the song's id, also in a run that never read the list, and is handed
            // its path: a `file:` address is not something its FFmpeg opens on Windows.
            val resource = assertNotNull(files.resourceOf("local_${song.id}"))
            assertEquals(folder.resolve("album/A Song.wav").toAbsolutePath().toString(), resource.url)
            assertEquals("local_${song.id}", resource.videoId)
            assertEquals("device-file", resource.profileId)
            assertEquals(resource.url, DesktopLocalFiles { listOf(folder) }.resourceOf("local_${song.id}")?.url)
            assertNull(files.resourceOf("local_12345"))
            assertNull(files.resourceOf("dQw4w9WgXcQ"))

            // The same number at every read; a file that is gone has no address.
            assertEquals(song.id, fileNumber(folder.resolve("album/../album/A Song.wav")))
            Files.delete(folder.resolve("album/A Song.wav"))
            assertNull(files.resourceOf("local_${song.id}"))
        }

    @Test
    fun videoFilesAreSongsOnlyForWhoAsksForThem() =
        inMusicFolder { folder ->
            folder.resolve("A Song.wav").writeBytes(wav(21))
            // H.264 video with AAC sound, 32 seconds, from the player's own test files.
            Files.copy(Path.of("../shared/src/desktopTest/resources/ffmpeg/canvas-source.mp4"), folder.resolve("A Music Video.mp4"))
            folder.resolve("clip.MP4").writeBytes(wav(3))

            val without = DesktopLocalFiles { listOf(folder) }
            assertEquals(listOf("A Song"), runBlocking { without.tracks() }.map { it.title })

            val with = DesktopLocalFiles(includeVideos = { true }) { listOf(folder) }
            val tracks = runBlocking { with.tracks() }
            assertEquals(setOf("A Song", "A Music Video"), tracks.map { it.title }.toSet())
            val video = tracks.single { it.title == "A Music Video" }
            assertTrue(video.durationMs in 31_500..32_500, "read ${video.durationMs} ms")
            assertEquals(folder.resolve("A Music Video.mp4").toAbsolutePath().toString(), with.resourceOf("local_${video.id}")?.url)

            // A video put in the likes or in a playlist while they were listed still plays once they are not.
            assertEquals(with.resourceOf("local_${video.id}")?.url, without.resourceOf("local_${video.id}")?.url)
            assertEquals(with.resourceOf("local_${video.id}")?.url, DesktopLocalFiles { listOf(folder) }.resourceOf("local_${video.id}")?.url)
        }
}
