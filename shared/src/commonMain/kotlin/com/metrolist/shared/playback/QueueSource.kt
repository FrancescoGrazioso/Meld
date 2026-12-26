package com.metrolist.shared.playback

import com.meld.spotify.playback.isSpotifyQueueSource
import com.metrolist.shared.model.SongItem

const val QUEUE_SOURCE_ADDED_MANUALLY = "metrolist:queue-source:added-manually"
const val QUEUE_SOURCE_AUTO_MIX = "metrolist:queue-source:auto-mix"
const val QUEUE_SOURCE_RECOMMENDED = "metrolist:queue-source:recommended"

fun String?.isRecommendedQueueSource(): Boolean = this == QUEUE_SOURCE_RECOMMENDED || this == "Recommended"

fun String?.isAutoMixQueueSource(): Boolean = this == QUEUE_SOURCE_AUTO_MIX

fun String?.isRecommendationGeneratedQueueSource(): Boolean = isRecommendedQueueSource() || isAutoMixQueueSource()

// Meld: a song a Spotify source queues is not one the listener added by hand. It keeps the source's tag,
// which is how the feeder knows its own queue and goes on feeding it.
fun SongItem.asManuallyAddedQueueItem(): SongItem =
    if (queueSourceTitle.isSpotifyQueueSource()) this else copy(queueSourceTitle = QUEUE_SOURCE_ADDED_MANUALLY)

/** The index after the songs the user queued right behind the current one. */
internal fun List<SongItem>.queuedSongsEnd(currentIndex: Int): Int {
    var end = (currentIndex + 1).coerceIn(0, size)
    while (end < size && this[end].queueSourceTitle == QUEUE_SOURCE_ADDED_MANUALLY) end++
    return end
}

/** The songs the user queued next to the one at [index] in the unshuffled order. Shuffle alone never puts a song in it. */
internal fun List<SongItem>.queuedBlock(index: Int): IntRange {
    if (index !in indices) return IntRange.EMPTY
    var start = index
    while (start > 0 && this[start - 1].queueSourceTitle == QUEUE_SOURCE_ADDED_MANUALLY) start--
    return start until queuedSongsEnd(index)
}

private fun String?.queuePlaylistId(): String? = this?.removePrefix("VL")?.takeIf(String::isNotBlank)

fun SongItem.fromPlaylist(playlistId: String?): SongItem = playlistId.queuePlaylistId()?.let { copy(queuePlaylistId = it) } ?: this

fun List<SongItem>.fromPlaylist(playlistId: String?): List<SongItem> {
    val id = playlistId.queuePlaylistId() ?: return this
    return map { it.copy(queuePlaylistId = id) }
}
