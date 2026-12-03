package com.meld.spotify.likes

import com.metrolist.shared.BuildConfig
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import kotlin.time.Clock

private const val DAY_MILLIS = 24L * 60 * 60 * 1000

/** How many songs a line of the report holds. */
private const val PER_LINE = 20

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
): String {
    fun daysAgo(at: Long) = (now - at) / DAY_MILLIS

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
    val listed = recency.toSet()
    val origins = data.origins.filterKeys { it in listed }.values.groupingBy { it }.eachCount()
    return buildString {
        appendLine("Meld liked order report 1")
        appendLine("app=$appVersion firstImportDaysAgo=${if (firstImportAt > 0) daysAgo(firstImportAt).toString() else "-"} spotifyInUse=${data.spotifyInUse}")
        appendLine(
            "songs=${recency.size} dated=${recency.count { it in data.dates }} held=${recency.count { it in held }} " +
                "copied=${origins[LikeOrigin.COPIED] ?: 0} anchor=${origins[LikeOrigin.ANCHOR] ?: 0} " +
                "own=${origins[LikeOrigin.OWN] ?: 0} unknown=${origins[LikeOrigin.UNKNOWN] ?: 0} " +
                "datedNotListed=${data.dates.keys.count { it !in listed }}",
        )
        // Where the first songs of upstream's list are shown: says at a glance whether the order was changed at all.
        appendLine("shownTop=" + shown.take(PER_LINE).joinToString(" ") { recency.indexOf(it).toString() })
        tokens.chunked(PER_LINE).forEach { appendLine(it.joinToString(" ")) }
    }.trimEnd()
}

/** The report of this installation, as it is now. */
fun likedOrderReport(): String =
    likedOrderReport(
        recency = SongLikeState.upstreamLikedSongRecency,
        data = SpotifyLikedOrder.data,
        held = HeldLikes.likes,
        now = Clock.System.now().toEpochMilliseconds(),
        firstImportAt = Settings.shared.meldSpotifyLikesFirstImportAt,
        appVersion = BuildConfig.APP_VERSION,
    )
