package com.meld.spotify.likes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.concurrent.Volatile

/**
 * How a song liked on Spotify came to be liked here, which says what its place in upstream's list is worth.
 * Stored with the liked track, so the numbers stay as they are.
 */
object LikeOrigin {
    /** Written before origins were kept; told apart once by [resolveLikeOrigins]. */
    const val UNKNOWN = 0

    /** Meld copied the like over from Spotify long after it was made: its place in the list is when Meld copied it. */
    const val COPIED = 1

    /** Liked here and on Spotify at about the same time: its place in the list and Spotify's date agree. */
    const val ANCHOR = 2

    /** The user liked it here on their own; Spotify's date is that of another like and says nothing of this one. */
    const val OWN = 3
}

/**
 * What the like sync knows of the liked songs that are also liked on Spotify, by YouTube id: when Spotify
 * says they were liked, in epoch milliseconds, and the [LikeOrigin] of each.
 */
data class SpotifyLikeOrderData(
    val dates: Map<String, Long> = emptyMap(),
    val origins: Map<String, Int> = emptyMap(),
) {
    /**
     * With the likes kept off YouTube Music. Upstream's list puts those on top at every read of YouTube,
     * whenever they were made, so their place in it says nothing: each is placed by its date as a copy is,
     * Spotify's date where the song is liked there too, else the moment it was liked here.
     */
    fun withHeld(held: Map<String, Long>): SpotifyLikeOrderData =
        if (held.isEmpty()) {
            this
        } else {
            SpotifyLikeOrderData(
                dates = held + dates,
                origins = origins + held.keys.associateWith { LikeOrigin.COPIED },
            )
        }
}

/**
 * Puts the liked songs in the order they were liked, wherever upstream sorts its liked songs by date added.
 *
 * Upstream keeps no dates, only a list of ids, newest first. With a YouTube Music account that list follows
 * YouTube's, which is right for every like the user made and wrong for the likes Meld copied from Spotify:
 * those sit where they were when Meld sent them. See [orderLikes] for how the two are put together.
 */
object SpotifyLikedOrder {
    /** Compose state, so readers follow it. */
    var data by mutableStateOf(SpotifyLikeOrderData())
        private set

    @Volatile
    private var last: Triple<List<String>, SpotifyLikeOrderData, List<String>>? = null

    fun update(data: SpotifyLikeOrderData) {
        if (data != this.data) this.data = data
    }

    /**
     * [recency], upstream's own list as it changes, in the order of [apply]. It follows what Spotify and the
     * held likes say as well, and its value is always worked out from the list as it is at that moment.
     */
    fun ordered(recency: StateFlow<List<String>>): StateFlow<List<String>> = OrderedLikes(recency)

    /** [recency] is upstream's list; it is returned as it is while nothing from Spotify is known. */
    fun apply(recency: List<String>): List<String> {
        val data = data.withHeld(HeldLikes.likes)
        last?.let { (from, with, result) -> if (from === recency && with == data) return result }
        return orderLikes(recency, data).also { last = Triple(recency, data, it) }
    }
}

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class OrderedLikes(
    private val recency: StateFlow<List<String>>,
) : StateFlow<List<String>> {
    override val value: List<String> get() = SpotifyLikedOrder.apply(recency.value)

    override val replayCache: List<List<String>> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<List<String>>): Nothing {
        combine(recency, snapshotFlow { SpotifyLikedOrder.data }, snapshotFlow { HeldLikes.likes }) { list, _, _ -> SpotifyLikedOrder.apply(list) }
            .distinctUntilChanged()
            .collect(collector)
        awaitCancellation()
    }
}

/**
 * [recency], newest first, with the likes Meld copied from Spotify moved to where their Spotify date puts them.
 *
 * Every other song keeps the order upstream has it in: a like the user made is where YouTube lists it. Of
 * those, an [LikeOrigin.ANCHOR] also has a date, and the copied likes are placed against the anchors: each
 * goes right above the first anchor that is not newer than it. A song without a date is thus taken to be
 * newer than the copies around it, unless an anchor above it says otherwise; the songs YouTube lists under
 * every anchor, liked there before Meld came, end up above the old likes copied from Spotify.
 *
 * An anchor dated later than one above it is held to that one's date, so the order of the user's own likes
 * never changes. Two copies of the same instant keep upstream's order.
 */
internal fun orderLikes(
    recency: List<String>,
    data: SpotifyLikeOrderData,
): List<String> {
    val dates = data.dates
    if (dates.isEmpty()) return recency

    fun isCopy(id: String) = id in dates && (data.origins[id] ?: LikeOrigin.UNKNOWN).let { it == LikeOrigin.COPIED || it == LikeOrigin.UNKNOWN }

    val copies = recency.filter(::isCopy).sortedByDescending { dates.getValue(it) }
    if (copies.isEmpty()) return recency
    val result = ArrayList<String>(recency.size)
    var next = 0
    var ceiling = Long.MAX_VALUE
    for (id in recency) {
        if (isCopy(id)) continue
        if (data.origins[id] == LikeOrigin.ANCHOR) {
            ceiling = minOf(ceiling, dates[id] ?: ceiling)
            while (next < copies.size && dates.getValue(copies[next]) > ceiling) result += copies[next++]
        }
        result += id
    }
    while (next < copies.size) result += copies[next++]
    return if (result == recency) recency else result
}

/** A liked track as the origins are told from: its song, Spotify's date, and when Meld first matched the two. */
internal data class UnresolvedLike(
    val youtubeId: String,
    val likedAt: Long,
    /** Null when no match is on record. */
    val matchedAt: Long?,
)

/** Likes made within this long of each other, or of the day Meld came, count as made at the same time. */
internal const val ANCHOR_WINDOW_MILLIS = 7L * 24 * 60 * 60 * 1000

/** This many old likes in a row, with no like of the user's between them, is a library brought in at once. */
internal const val BULK_RUN = 10

/** A library is brought in within this long: its tracks are all matched in one go. */
private const val IMPORT_SPAN_MILLIS = 24L * 60 * 60 * 1000

/**
 * When this installation first brought a Spotify library in, as far as the matches tell: the first time
 * [BULK_RUN] or more tracks were matched within a day, each long after it was liked. Null when that never
 * happened, so no library was copied here. A device that is opened now and then also matches likes late,
 * a few each time: they come after and are not what is looked for.
 * It is this device own date: another device of the same account brought the library in on another day.
 */
internal fun estimateFirstImport(likes: List<UnresolvedLike>): Long? {
    val late = likes.mapNotNull { like -> like.matchedAt?.takeIf { it - like.likedAt > ANCHOR_WINDOW_MILLIS } }.sorted()
    var end = 0
    for (start in late.indices) {
        while (end < late.size && late[end] - late[start] <= IMPORT_SPAN_MILLIS) end++
        if (end - start >= BULK_RUN) return late[start]
    }
    return null
}

/**
 * Tells the origin of the likes that have none on record, from Spotify's dates and from where upstream's
 * list has the songs.
 *
 * A like made since Meld came ([firstImportAt], less [ANCHOR_WINDOW_MILLIS]) was made here or copied soon
 * after: the list has it where it belongs, an anchor. An older like was there before. Where [BULK_RUN] or
 * more of the older ones stand in one row of Spotify likes, from the first to the last of them is a library
 * brought in at once, by this device or by another of the account, and all of it is copied. An older like
 * that the list has under the lowest of those rows was liked on YouTube before anything was brought in: the
 * user's own. Any other older like is a copy made on its own.
 *
 * Whether a like is older is told by the date alone, never by how late this device matched it: a device
 * that is opened once a month learns of every like late, and they are no less the user's.
 *
 * [dated] are all the songs with a Spotify date and [copied] those already known to be copies, which count
 * towards the rows; a song missing from [recency] is left out of the answer and asked about again later.
 */
internal fun resolveLikeOrigins(
    recency: List<String>,
    unresolved: List<UnresolvedLike>,
    dated: Set<String>,
    copied: Set<String> = emptySet(),
    firstImportAt: Long? = estimateFirstImport(unresolved),
): Map<String, Int> {
    if (unresolved.isEmpty()) return emptyMap()
    val byId = unresolved.associateBy { it.youtubeId }

    fun older(like: UnresolvedLike) = firstImportAt != null && like.likedAt < firstImportAt - ANCHOR_WINDOW_MILLIS

    // The rows of Spotify likes in upstream's list, as index ranges.
    val bulk = BooleanArray(recency.size)
    var lowestBulk = -1
    var start = 0
    while (start < recency.size) {
        if (recency[start] !in dated) {
            start++
            continue
        }
        var end = start
        while (end + 1 < recency.size && recency[end + 1] in dated) end++
        // The library is what lies between the first and the last of the older likes; a like made here just
        // before or after it only happens to touch the row.
        val olderOnes = (start..end).filter { index -> recency[index] in copied || byId[recency[index]]?.let(::older) == true }
        if (olderOnes.size >= BULK_RUN) {
            for (index in olderOnes.first()..olderOnes.last()) bulk[index] = true
            lowestBulk = olderOnes.last()
        }
        start = end + 1
    }
    // A small library brought in makes no row long enough: the lowest like this device is known to have copied marks it.
    if (lowestBulk < 0) lowestBulk = recency.indexOfLast { it in copied }
    val result = HashMap<String, Int>()
    recency.forEachIndexed { index, id ->
        val like = byId[id] ?: return@forEachIndexed
        result[id] =
            when {
                bulk[index] -> LikeOrigin.COPIED
                !older(like) -> LikeOrigin.ANCHOR
                lowestBulk in 0 until index -> LikeOrigin.OWN
                else -> LikeOrigin.COPIED
            }
    }
    return result
}
