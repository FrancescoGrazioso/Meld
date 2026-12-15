package com.meld.spotify.download

import com.meld.spotify.SpotifyNotice
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.playback.SpotifyTrackResolver
import com.meld.spotify.playback.resolveList
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * The app's own song downloads, as each platform runs them. Returns how many of [songs] it took into
 * its queue: songs already downloaded or already waiting are not counted.
 */
fun interface SongDownloads {
    suspend fun queue(songs: List<SongItem>): Int
}

/**
 * How a download of Spotify tracks went. [found] tracks have a YouTube song, of which [queued] were
 * new to the app's downloads; [notFound] have none; [unreachable] could not be looked up because
 * YouTube did not answer, and are worth another try.
 */
data class SpotifyDownloadResult(
    val queued: Int,
    val found: Int,
    val notFound: Int,
    val unreachable: Int,
)

/** The one line that says how the download went, for where no dialog shows the counts. */
fun SpotifyDownloadResult.notice(): SpotifyNotice =
    when {
        queued > 0 -> SpotifyNotice.DOWNLOAD_STARTED
        found > 0 -> SpotifyNotice.NOTHING_NEW
        unreachable > 0 -> SpotifyNotice.FAILED
        else -> SpotifyNotice.NO_MATCH
    }

/**
 * Downloads Spotify tracks through the app's own downloads: each track is matched to the YouTube song
 * that plays for it, exactly as for playback, and those songs are queued. Nothing here stores audio.
 */
class SpotifyDownloads(
    private val resolver: SpotifyTrackResolver,
    private val downloads: SongDownloads,
    /** The ids of the songs the app holds as downloads, as they change. */
    val downloadedIds: Flow<Set<String>> = flowOf(emptySet()),
) {
    /** [onProgress] is told how many of the tracks have been looked up so far. */
    suspend fun download(
        tracks: List<SpotifyTrack>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): SpotifyDownloadResult {
        val found = resolver.resolveList(tracks, onProgress)
        val queued = if (found.songs.isEmpty()) 0 else downloads.queue(found.songs)
        return SpotifyDownloadResult(queued = queued, found = found.songs.size, notFound = found.notFound, unreachable = found.unreachable)
    }
}
