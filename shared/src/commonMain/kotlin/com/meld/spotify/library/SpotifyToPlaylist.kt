package com.meld.spotify.library

import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.playback.SpotifyTrackResolver
import com.meld.spotify.playback.resolveList
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

/**
 * A Spotify list on its way into one of the app's own playlists, see [SpotifyToPlaylist]. [total] is 0
 * while the list itself is still being read. [songs] is null until every track has been looked up; then
 * it holds the songs to add, and [missing] says how many tracks are left out.
 */
data class SpotifyToPlaylistState(
    val title: String,
    val done: Int = 0,
    val total: Int = 0,
    val songs: List<SongItem>? = null,
    /** Tracks with no song on YouTube Music. */
    val notFound: Int = 0,
    /** Tracks YouTube could not be asked about: another try may find them. */
    val unreachable: Int = 0,
    /** The list could not be read from Spotify. */
    val error: SpotifyError? = null,
) {
    val missing: Int get() = notFound + unreachable

    /** Every track has its song: there is nothing to tell the user before the playlist is chosen. */
    val complete: Boolean get() = songs?.isNotEmpty() == true && missing == 0
}

/**
 * A host's own "add to playlist" for a list of songs, where it has one that anything can open: the desktop's
 * dialog. Where a host gives none, the songs go to the one of the shared mobile app.
 */
class HostAddToPlaylist(
    val open: (List<SongItem>) -> Unit,
)

/**
 * "Add to playlist" for a whole Spotify list, where the playlist is one of the app's own: a local one or one
 * of the YouTube Music account. Such a playlist holds YouTube songs, so every track is first matched to the
 * song that plays for it, as playing or downloading the list would; a list never played before costs a
 * search a track, which is why this has a progress to show and can be [close]d half way. What it ends with
 * is the songs: choosing the playlist and saving to it is the app's own "add to playlist", which the host
 * opens with them ([take]).
 *
 * One list at a time: opening another drops the one in hand.
 */
class SpotifyToPlaylist(
    private val resolver: SpotifyTrackResolver,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow<SpotifyToPlaylistState?>(null)
    private var job: Job? = null

    // Which list is in hand, by the count of those opened: what a dropped one still has to say is not written.
    @Volatile
    private var run = 0

    /** Null while no list is in hand. */
    val state: StateFlow<SpotifyToPlaylistState?> = mutableState.asStateFlow()

    /** For every track of a list named [title]; [tracks] loads them and may throw a [SpotifyError]. */
    fun open(
        title: String,
        tracks: suspend () -> List<SpotifyTrack>,
    ) {
        job?.cancel()
        val mine = ++run
        mutableState.value = SpotifyToPlaylistState(title)

        fun write(change: (SpotifyToPlaylistState) -> SpotifyToPlaylistState) = mutableState.update { if (run == mine && it != null) change(it) else it }
        job =
            scope.launch {
                try {
                    val found = resolver.resolveList(tracks()) { done, total -> write { it.copy(done = done, total = total) } }
                    write { it.copy(songs = found.songs, notFound = found.notFound, unreachable = found.unreachable) }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: SpotifyError) {
                    write { it.copy(error = error) }
                }
            }
    }

    /** Hands the songs found to whoever goes on with them, and is done with the list. Null when they are not all looked up yet. */
    fun take(): List<SongItem>? {
        val songs = mutableState.value?.songs ?: return null
        close()
        return songs
    }

    /** Drops the list in hand, looked up or not. What was matched stays matched for the next time. */
    fun close() {
        job?.cancel()
        run++
        mutableState.value = null
    }
}
