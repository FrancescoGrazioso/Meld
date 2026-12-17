package com.meld.spotify.library

import com.meld.spotify.SpotifyTrackItem

/** How a track list is shown; [SPOTIFY] is the order Spotify gives it, the only one a playlist can be reordered in. */
enum class SpotifyTrackSort { SPOTIFY, TITLE, ARTIST, ALBUM, DURATION, DATE_ADDED }

/** Which way an order goes unless the user says otherwise: by date the newest first, by anything else from the start. */
val SpotifyTrackSort.startsDescending: Boolean get() = this == SpotifyTrackSort.DATE_ADDED

/** What a track list is ordered by, and which way. */
data class SpotifyTrackOrder(
    val sort: SpotifyTrackSort = SpotifyTrackSort.SPOTIFY,
    val descending: Boolean = sort.startsDescending,
) {
    /** The list as Spotify gives it, from its first track to its last. */
    val isSpotifys: Boolean get() = sort == SpotifyTrackSort.SPOTIFY && !descending
}

/** True when the list is shown as Spotify has it, whole and in its own order. */
fun isSpotifyArrangement(
    query: String,
    order: SpotifyTrackOrder,
): Boolean = query.isBlank() && order.isSpotifys

/**
 * The entries matching [query] in their title, artists or album, in the given [order]. Entries that
 * compare equal keep Spotify's order, save by [SpotifyTrackSort.DATE_ADDED] from the oldest, which is the newest
 * first turned round; those without a date come last there, whichever way it goes. An entry without a track (an episode, a removed track) has nothing to search or
 * sort by: it stays only in the plain view.
 */
fun List<SpotifyTrackItem>.arranged(
    query: String,
    order: SpotifyTrackOrder,
): List<SpotifyTrackItem> {
    if (isSpotifyArrangement(query, order)) return this
    val words = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
    val matching =
        filter { item ->
            val track = item.track ?: return@filter false
            val text = "${track.name} ${track.artists.joinToString(" ") { it.name }} ${track.album?.name.orEmpty()}".lowercase()
            words.all { it in text }
        }

    // Both ways are stable: the tracks of one artist or album stay as Spotify has them.
    fun <T : Comparable<T>> List<SpotifyTrackItem>.by(value: (SpotifyTrackItem) -> T) =
        if (order.descending) sortedByDescending(value) else sortedBy(value)
    return when (order.sort) {
        SpotifyTrackSort.SPOTIFY -> {
            if (order.descending) matching.reversed() else matching
        }

        SpotifyTrackSort.TITLE -> {
            matching.by { it.track?.name.orEmpty().lowercase() }
        }

        SpotifyTrackSort.ARTIST -> {
            matching.by { it.track?.artists?.firstOrNull()?.name.orEmpty().lowercase() }
        }

        SpotifyTrackSort.ALBUM -> {
            matching.by { it.track?.album?.name.orEmpty().lowercase() }
        }

        SpotifyTrackSort.DURATION -> {
            matching.by { it.track?.durationMs ?: 0L }
        }

        // ISO dates sort as text. Tracks put in a playlist together share one date, often all that it has: oldest
        // first is the other way turned round, those included, or it would change nothing there.
        SpotifyTrackSort.DATE_ADDED -> {
            val (dated, undated) = matching.partition { !it.addedAt.isNullOrEmpty() }
            val newestFirst = dated.sortedByDescending { it.addedAt.orEmpty() }
            (if (order.descending) newestFirst else newestFirst.reversed()) + undated
        }
    }
}

private const val ASCENDING = "ASC"
private const val DESCENDING = "DESC"

/** The orders the user chose, one "key=SORT" per line as the setting holds them, "key=SORT:DESC" where it goes the other way. */
fun spotifyOrderOf(
    stored: String,
    key: String,
): SpotifyTrackOrder {
    val text = stored.lineSequence().firstOrNull { it.substringBefore('=') == key }?.substringAfter('=') ?: return SpotifyTrackOrder()
    val sort = SpotifyTrackSort.entries.firstOrNull { it.name == text.substringBefore(':') } ?: return SpotifyTrackOrder()
    return when (text.substringAfter(':', "")) {
        ASCENDING -> SpotifyTrackOrder(sort, descending = false)
        DESCENDING -> SpotifyTrackOrder(sort, descending = true)
        else -> SpotifyTrackOrder(sort)
    }
}

/** [stored] with the order of [key] set to [order]; the newest [limit] lists are kept. */
fun withSpotifyOrder(
    stored: String,
    key: String,
    order: SpotifyTrackOrder,
    limit: Int = 200,
): String {
    val others = stored.lineSequence().filter { it.isNotBlank() && it.substringBefore('=') != key }.toList()
    val way = if (order.descending == order.sort.startsDescending) "" else if (order.descending) ":$DESCENDING" else ":$ASCENDING"
    val lines = if (order.isSpotifys) others else others + "$key=${order.sort.name}$way"
    return lines.takeLast(limit).joinToString("\n")
}
