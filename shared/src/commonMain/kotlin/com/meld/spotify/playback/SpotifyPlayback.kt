package com.meld.spotify.playback

import com.meld.spotify.SpotifyTrack
import com.metrolist.shared.model.SongItem

/** Plays Spotify tracks by matching each one to a YouTube Music song before it enters the queue. */
interface SpotifyPlayback {
    /**
     * Starts playback at [startIndex]; the tracks before it are queued before it once it plays.
     * With [shuffle] the player's shuffle is switched on and the other tracks follow in random order.
     *
     * [more] returns the next batch of the same source (never empty), or null when the source is
     * exhausted. It throws when the batch could not be loaded and is then asked again after a pause.
     * It is asked only as the queue runs low, or ahead of that while the player shuffles.
     *
     * [then] are songs that follow the source and are no Spotify tracks, such as the files of the device
     * kept in a playlist: queued as they are, behind the last track, once the source has given all it has.
     *
     * [source] names the list [tracks] and [more] are, in its own order, for a player that can read it again:
     * a queue the app was closed on is then gone on with at the next start. Null for anything else, such as a
     * searched or sorted view of a list.
     */
    fun play(
        tracks: List<SpotifyTrack>,
        startIndex: Int = 0,
        title: String? = null,
        shuffle: Boolean = false,
        then: List<SongItem> = emptyList(),
        source: String? = null,
        more: (suspend () -> List<SpotifyTrack>?)? = null,
    )

    fun playNext(tracks: List<SpotifyTrack>)

    fun addToQueue(tracks: List<SpotifyTrack>)
}
