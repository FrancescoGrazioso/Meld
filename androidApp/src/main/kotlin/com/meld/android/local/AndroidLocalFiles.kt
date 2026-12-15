package com.meld.android.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.meld.local.LocalFiles
import com.meld.local.LocalTrack
import com.meld.local.localTrackId
import com.metrolist.shared.playback.CACHED_AUDIO_PROFILE_ID
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The permission that lets an app read the audio files other apps put on the device. */
internal val localFilesPermission: String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

internal fun Context.canReadLocalFiles(): Boolean =
    ContextCompat.checkSelfPermission(this, localFilesPermission) == PackageManager.PERMISSION_GRANTED

private val albumArt: Uri = Uri.parse("content://media/external/audio/albumart")

/** Shorter than this is a ringtone or a voice note far more often than a song. */
private const val MIN_DURATION_MS = 20_000L

/**
 * The device's music as Android's media collection lists it. Only what it marks as music, so ringtones,
 * alarms and recordings stay out; the downloads Meld itself saved to the shared Music folder are there too,
 * as the files they are.
 */
class AndroidLocalFiles(
    private val context: Context,
) : LocalFiles {
    override suspend fun tracks(): List<LocalTrack> =
        withContext(Dispatchers.IO) {
            if (!context.canReadLocalFiles()) throw SecurityException("No access to the audio files")
            val collection =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                } else {
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                }
            val columns =
                arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.ALBUM_ID,
                    MediaStore.Audio.Media.DURATION,
                    MediaStore.Audio.Media.DATE_ADDED,
                )
            val tracks = ArrayList<LocalTrack>()
            context.contentResolver
                .query(
                    collection,
                    columns,
                    "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                    null,
                    "${MediaStore.Audio.Media.DATE_ADDED} DESC",
                )?.use { cursor ->
                    val id = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val title = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artist = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val album = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val albumId = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                    val duration = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val added = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                    while (cursor.moveToNext()) {
                        val length = cursor.getLong(duration)
                        if (length in 1 until MIN_DURATION_MS) continue
                        tracks +=
                            LocalTrack(
                                id = cursor.getLong(id),
                                title = cursor.getString(title).orEmpty().ifBlank { "?" },
                                artist = cursor.getString(artist)?.takeUnless { it == MediaStore.UNKNOWN_STRING },
                                album = cursor.getString(album)?.takeUnless { it == MediaStore.UNKNOWN_STRING },
                                durationMs = length,
                                artwork =
                                    cursor
                                        .getLong(albumId)
                                        .takeIf { it > 0 }
                                        ?.let { ContentUris.withAppendedId(albumArt, it).toString() },
                                addedAt = cursor.getLong(added),
                            )
                    }
                }
            tracks
        }
}

/**
 * What the player opens for [song] when it is a file Meld listed, or null for any other song. The address is
 * the collection's own for the file, so nothing is copied and nothing is asked of the network.
 */
internal fun localFileResource(song: SongItem): PlaybackResource? {
    val id = localTrackId(song.id) ?: return null
    return PlaybackResource(
        videoId = song.id,
        url = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString(),
        headers = emptyMap(),
        loudnessDb = null,
        expiresAt = null,
        clientName = "local",
        // As a downloaded song: a file already on the device is not copied into the audio cache.
        profileId = CACHED_AUDIO_PROFILE_ID,
        requireBoundedRange = false,
        allowPlaybackTrackingFallback = false,
    )
}

/**
 * Whether the player was handed a file Meld listed ([localFileResource]).
 *
 * Such a file goes by the profile of a downloaded song so that it is not copied into the audio cache, and that
 * profile also has the app check that a download plays as long as its header says, to find one that was cut
 * short. A file of the device is not a download: an MP3 of variable bitrate with no length in its header is
 * given a length worked out from its first frame, often several times the real one, and would end in a
 * playback error where it simply ends.
 */
internal fun PlaybackResource.isLocalFile(): Boolean = localTrackId(videoId) != null
