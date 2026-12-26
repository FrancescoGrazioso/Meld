package com.metrolist.shared.playback

import com.meld.spotify.playback.isSpotifyQueueSource
import com.metrolist.shared.model.SongItem

fun enqueueOrStartQueue(
    songs: List<SongItem>,
    currentSong: SongItem?,
    preventDuplicates: Boolean,
    startQueue: (List<SongItem>, Boolean) -> Unit,
    enqueue: (List<SongItem>) -> Unit,
) {
    if (songs.isEmpty()) return
    if (currentSong == null) {
        startQueue(if (preventDuplicates) songs.distinctBy { it.id } else songs, false)
    } else {
        enqueue(songs)
    }
}

fun enqueueSongs(
    queue: MusicQueue,
    songs: List<SongItem>,
    playNext: Boolean,
    preventDuplicates: Boolean,
    beforeUpcoming: Boolean,
) {
    if (playNext) {
        queue.playNext(songs.map(SongItem::asManuallyAddedQueueItem), preventDuplicates)
        return
    }
    val playable = songs.filterNot { it.isUnavailable }
    val additions = if (preventDuplicates) playable.asReversed().distinctBy { it.id }.asReversed() else playable
    val (recommended, selected) = additions.partition { it.queueSourceTitle.isRecommendationGeneratedQueueSource() }
    if (preventDuplicates) queue.removeSongs(additions.mapTo(mutableSetOf()) { it.id }, keepCurrent = true)
    // Meld: a Spotify source feeds its queue in the source's order, so its songs go behind the queued ones
    // whatever the listener chose for the songs they add themselves.
    val sourced = selected.any { it.queueSourceTitle.isSpotifyQueueSource() }
    queue.addToQueue(
        selected.map(SongItem::asManuallyAddedQueueItem),
        preventDuplicates,
        queue.state.value.addToQueueIndex(beforeUpcoming && !sourced),
    )
    queue.addToQueue(recommended, preventDuplicates)
}
