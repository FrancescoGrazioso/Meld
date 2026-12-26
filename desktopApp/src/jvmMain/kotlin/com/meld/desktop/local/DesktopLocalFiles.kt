package com.meld.desktop.local

import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.meld.local.LocalFiles
import com.meld.local.LocalTrack
import com.meld.local.localTrackId
import com.metrolist.shared.playback.ffmpeg.FFmpegFrameGrabber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVInputFormat
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVDictionaryEntry
import org.bytedeco.ffmpeg.global.avformat.avformat_close_input
import org.bytedeco.ffmpeg.global.avformat.avformat_find_stream_info
import org.bytedeco.ffmpeg.global.avformat.avformat_open_input
import org.bytedeco.ffmpeg.global.avutil.av_dict_get
import org.bytedeco.javacpp.PointerPointer
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.nameWithoutExtension

/** What a song file is told by: the kinds of file the desktop player opens that are music. */
private val AUDIO_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "wma", "aiff", "aif", "alac")

/** The kinds of video file listed too when the listener asks for them: a music video is played for its sound. */
private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "mkv", "webm")

/** A folder of music is not this deep, and a walk that is has left it: a link back up, a backup of a disk. */
private const val MAX_DEPTH = 8

/** More files than this are not read: the list is one screen, and each file is opened to read its tags. */
private const val MAX_FILES = 20_000

/** Shorter than this is a ringtone or a sound of an app, as on Android. */
private const val MIN_DURATION_MS = 20_000L

/**
 * The song files of the computer's music folder, read with the FFmpeg the player has: title, artist, album
 * and length from the file's own tags, the file's name where it has none. No picture is read from the files.
 *
 * A file's number is made from where it is, so it is the same at every start; a file that is moved is another
 * song, as it is for Android's collection. [folders] are the places looked in; with [includeVideos] the video
 * files in them are songs too, played for their sound.
 */
class DesktopLocalFiles(
    private val includeVideos: () -> Boolean = { false },
    private val folders: () -> List<Path> = ::musicFolders,
) : LocalFiles {
    @Volatile
    private var byId: Map<Long, Path> = emptyMap()

    override suspend fun tracks(): List<LocalTrack> =
        withContext(Dispatchers.IO) {
            // Every file the player may be asked for is told where it is, the videos too: one kept in the likes or in
            // a playlist still plays after the videos were taken off the list.
            val everything = songFiles()
            byId = everything.associateBy { fileNumber(it) }
            val files = if (includeVideos()) everything else everything.filter { it.extension.lowercase() in AUDIO_EXTENSIONS }
            FFmpegFrameGrabber.tryLoad()
            files
                .mapNotNull { file ->
                    currentCoroutineContext().ensureActive()
                    read(file)
                }.sortedByDescending { it.addedAt }
        }

    /**
     * Where the file behind [songId] is, or null when the song is none of these files or the file is gone. A
     * song kept in the likes or in a playlist is asked for before the list was ever read: the folders are then
     * walked once, without opening the files.
     */
    fun fileOf(songId: String): Path? {
        val id = localTrackId(songId) ?: return null
        if (byId.isEmpty()) byId = songFiles().associateBy { fileNumber(it) }
        return byId[id]?.takeIf { it.isRegularFile() }
    }

    /**
     * What the player opens for [songId]. The file is named by its path, as a downloaded song is: the player's
     * FFmpeg opens a path on every system, and on Windows it does not open the same file written as a `file:`
     * address.
     */
    fun resourceOf(songId: String): PlaybackResource? {
        val file = fileOf(songId) ?: return null
        return PlaybackResource(
            videoId = songId,
            url = file.toAbsolutePath().toString(),
            headers = emptyMap(),
            loudnessDb = null,
            expiresAt = null,
            clientName = "local",
            profileId = "device-file",
        )
    }

    private fun songFiles(): List<Path> =
        folders()
            .filter(Files::isDirectory)
            .flatMap { folder ->
                val found = mutableListOf<Path>()
                runCatching { Files.walkFileTree(folder, emptySet(), MAX_DEPTH, SongFileCollector(found, AUDIO_EXTENSIONS + VIDEO_EXTENSIONS)) }
                found
            }.distinct()
            .take(MAX_FILES)

    private fun read(file: Path): LocalTrack? {
        val tags = runCatching { readTags(file) }.getOrNull()
        val duration = tags?.durationMs ?: 0
        if (duration in 1 until MIN_DURATION_MS) return null
        return LocalTrack(
            id = fileNumber(file),
            title = tags?.title?.takeIf(String::isNotBlank) ?: file.nameWithoutExtension,
            artist = tags?.artist,
            album = tags?.album,
            durationMs = duration,
            artwork = null,
            addedAt = runCatching { Files.getLastModifiedTime(file).toMillis() / 1000 }.getOrDefault(0),
        )
    }

    companion object {
        /** The one the app uses; the player asks it where a file is. */
        val shared by lazy { DesktopLocalFiles(includeVideos = { Settings.shared.meldLocalVideos }) }
    }
}

/**
 * Gathers the song files of a walk into [found]. A folder the system keeps closed is passed over: macOS
 * closes the Music app's library inside the music folder, and a walk that stops there loses every other file.
 */
private class SongFileCollector(
    private val found: MutableList<Path>,
    private val kinds: Set<String>,
) : SimpleFileVisitor<Path>() {
    override fun visitFile(
        file: Path,
        attrs: BasicFileAttributes,
    ): FileVisitResult {
        if (file.isRegularFile() && file.extension.lowercase() in kinds) found.add(file)
        return if (found.size < MAX_FILES) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
    }

    override fun visitFileFailed(
        file: Path,
        exc: IOException,
    ): FileVisitResult = FileVisitResult.CONTINUE
}

private class Tags(
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
)

/** The tags of the file and of its first streams: Ogg and Opus keep theirs on the stream. */
private fun readTags(file: Path): Tags? {
    val input = AVFormatContext(null)
    if (avformat_open_input(input, file.toString(), null as AVInputFormat?, null as AVDictionary?) < 0) return null
    try {
        avformat_find_stream_info(input, null as PointerPointer<*>?)
        val sources = listOfNotNull(input.metadata()) + (0 until input.nb_streams()).mapNotNull { input.streams(it)?.metadata() }

        fun tag(name: String): String? =
            sources.firstNotNullOfOrNull { dictionary ->
                av_dict_get(dictionary, name, null as AVDictionaryEntry?, 0)?.value()?.getString(Charsets.UTF_8)?.trim()?.takeIf(String::isNotEmpty)
            }
        // In microseconds; a file whose length FFmpeg cannot tell has none.
        val duration = input.duration().takeIf { it > 0 }?.div(1000) ?: 0
        return Tags(tag("title"), tag("artist") ?: tag("album_artist"), tag("album"), duration)
    } finally {
        avformat_close_input(input)
    }
}

/**
 * A number for the file from where it is: the same at every start and on every read, and never negative,
 * as the ids of the songs are written with it.
 */
internal fun fileNumber(file: Path): Long {
    // FNV-1a over the path as the system writes it.
    var hash = -0x340d631b7bdddcdbL
    file.toAbsolutePath().normalize().toString().forEach { char ->
        hash = (hash xor char.code.toLong()) * 0x100000001b3L
    }
    return hash and Long.MAX_VALUE
}

/** The user's music folder: the system's own where it names one, the usual place otherwise. */
private fun musicFolders(): List<Path> {
    val home = System.getProperty("user.home")?.let(Path::of) ?: return emptyList()
    val named = System.getenv("XDG_MUSIC_DIR")?.takeIf(String::isNotBlank)?.let(Path::of)
    return listOfNotNull(named, home.resolve("Music")).distinct()
}
