package com.meld.spotify.likes

private const val DAY_MILLIS = 24L * 60 * 60 * 1000

/** How many songs a line of the report holds. */
private const val PER_LINE = 20

/** What the like sync stands at, for [likedOrderReport]: how many of the liked tracks of Spotify it knows, and how far it is with them. */
internal data class LikedOrderState(
    val tracks: Int,
    /** Not looked up on YouTube yet. */
    val waiting: Int,
    /** Looked up, with no song that is sure enough. */
    val withoutSong: Int,
    val withoutDate: Int,
    val syncedAt: Long,
    val push: Boolean,
    val pull: Boolean,
    val toYouTube: Boolean,
)

/**
 * The shape of the liked songs' order, as text for a bug report: where upstream's list has each song and what
 * Meld knows of it. No title, artist or id is in it, so it can be pasted anywhere. An order that is wrong on
 * someone's account and right here is told from this; [orderLikes] can be run again on what it says.
 *
 * One token a song, in upstream's order, newest first: a letter for the [LikeOrigin] (`c` copied, `a` anchor,
 * `o` own, `u` not told yet), or `h` for a like kept off YouTube Music, followed by how many days ago Spotify
 * says it was liked. Songs Spotify has no date for are counted in runs: `.12` is twelve of them in a row.
 */
internal fun likedOrderReport(
    recency: List<String>,
    data: SpotifyLikeOrderData,
    held: Map<String, Long>,
    now: Long,
    firstImportAt: Long,
    appVersion: String,
    state: LikedOrderState,
): String {
    fun daysAgo(at: Long) = if (at > 0) ((now - at) / DAY_MILLIS).toString() else "-"

    val tokens = ArrayList<String>()
    var undated = 0

    fun flush() {
        if (undated > 0) tokens += ".$undated"
        undated = 0
    }
    recency.forEach { id ->
        val heldAt = held[id]
        val date = data.dates[id]
        when {
            // What [SpotifyLikeOrderData.withHeld] places a held like by: Spotify's date where there is one.
            heldAt != null -> {
                flush()
                tokens += "h${daysAgo(date ?: heldAt)}"
            }

            date == null -> {
                undated++
            }

            else -> {
                flush()
                val letter =
                    when (data.origins[id] ?: LikeOrigin.UNKNOWN) {
                        LikeOrigin.COPIED -> 'c'
                        LikeOrigin.ANCHOR -> 'a'
                        LikeOrigin.OWN -> 'o'
                        else -> 'u'
                    }
                tokens += "$letter${daysAgo(date)}"
            }
        }
    }
    flush()
    val shown = orderLikes(recency, data.withHeld(held))
    val places = recency.withIndex().associate { (index, id) -> id to index }
    val origins = data.origins.filterKeys { it in places }.values.groupingBy { it }.eachCount()
    return buildString {
        appendLine("Meld liked order report 2")
        appendLine("app=$appVersion firstImportDaysAgo=${daysAgo(firstImportAt)} spotifyInUse=${data.spotifyInUse}")
        appendLine(
            "tracks=${state.tracks} waiting=${state.waiting} withoutSong=${state.withoutSong} withoutDate=${state.withoutDate} " +
                "syncedDaysAgo=${daysAgo(state.syncedAt)} push=${state.push} pull=${state.pull} toYouTube=${state.toYouTube}",
        )
        appendLine(
            "songs=${recency.size} dated=${recency.count { it in data.dates }} held=${recency.count { it in held }} " +
                "copied=${origins[LikeOrigin.COPIED] ?: 0} anchor=${origins[LikeOrigin.ANCHOR] ?: 0} " +
                "own=${origins[LikeOrigin.OWN] ?: 0} unknown=${origins[LikeOrigin.UNKNOWN] ?: 0} " +
                "datedNotListed=${data.dates.keys.count { it !in places }}",
        )
        // Where the first songs shown are in upstream's list: says at a glance whether the order was changed at all.
        appendLine("shownTop=" + shown.take(PER_LINE).joinToString(" ") { places.getValue(it).toString() })
        tokens.chunked(PER_LINE).forEach { appendLine(it.joinToString(" ")) }
    }.trimEnd()
}
