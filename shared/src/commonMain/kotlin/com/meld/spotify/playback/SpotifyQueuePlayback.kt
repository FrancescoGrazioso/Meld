package com.meld.spotify.playback

import com.meld.spotify.SpotifyNotice
import com.meld.spotify.SpotifyNotices
import com.meld.spotify.SpotifyTrack
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.youtube.logging.YtLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/** The platform player as the feeder needs it. Its functions are called on the feeder's scope. */
interface SpotifyQueueTarget {
    val queueState: StateFlow<MusicQueueState>

    /** The player's shuffle, which the listener also switches from the queue screen. */
    val shuffleEnabled: StateFlow<Boolean>

    /** Replaces the queue with [songs] and plays the first; [shuffle] switches the player's shuffle on. */
    fun start(
        songs: List<SongItem>,
        title: String?,
        shuffle: Boolean,
    )

    /** Appends [songs] after the queued tracks and before the player's own recommendations. */
    fun addToQueue(songs: List<SongItem>)

    fun playNext(songs: List<SongItem>)

    /**
     * Reorders the queue to [entryKeys], which must be exactly the keys of its entries.
     * False when the player refused (a locked queue, a Listen Together guest) and the queue is as it was.
     */
    fun reorder(entryKeys: List<Long>): Boolean
}

/** What a source has when it is read again: its tracks in its own order, and the songs that follow them. */
class SpotifySourceContent(
    val tracks: List<SpotifyTrack>,
    val then: List<SongItem> = emptyList(),
)

/**
 * Where the feeder keeps the name of the source it is feeding from, so that the queue the player brings back
 * at the next start is gone on with: [read] and [write] are one kept text, empty when no source is unfinished.
 * [content] reads a source again by the name [SpotifyPlayback.play] was given; it has no tracks when the name
 * is of nothing any more, and throws as a page does when it could not be read.
 */
class SpotifyQueueMemory(
    val read: () -> String,
    val write: (String) -> Unit,
    val content: suspend (source: String) -> SpotifySourceContent,
)

/**
 * True while the playing queue is a Spotify source that still has tracks to queue. The player asks
 * before it adds recommendations of its own: they belong after the last track of the source.
 */
var spotifySourcePending: () -> Boolean = { false }
    private set

/**
 * What the last [SpotifyPlayback.play] and the enqueue calls after it could not play as asked.
 * [unavailable] has no acceptable YouTube match; [failed] could not be looked up (network, rate limit)
 * and will be tried again next time; [lowConfidence] play, but may be another version of the song.
 * [error] is set when the match database failed and feeding stopped.
 */
data class SpotifyPlaybackSummary(
    val title: String? = null,
    val unavailable: List<SpotifyTrack> = emptyList(),
    val failed: List<SpotifyTrack> = emptyList(),
    val lowConfidence: List<SpotifyTrack> = emptyList(),
    val error: Throwable? = null,
)

/** What every queue entry of a Spotify source is tagged with, followed by a number of its own for each source. */
const val QUEUE_SOURCE_PREFIX = "meld:queue-source:spotify:"

/**
 * Whether a queue entry's source is a Spotify list being fed to the player. Upstream's "add to queue" asks,
 * to leave such an entry its tag and its place behind the queued songs: see [SpotifyQueuePlayback].
 */
fun String?.isSpotifyQueueSource(): Boolean = this?.startsWith(QUEUE_SOURCE_PREFIX) == true

/**
 * Feeds the player queue with YouTube songs matched to Spotify tracks: the tapped track first, then
 * a few ahead of the listener and every track before the tapped one. While the player shuffles,
 * all that is left of the source is queued at once, drawn at random: the queue shows every track
 * and each plays once.
 * [scope] must be single-threaded and the thread the public functions are called from (the main
 * thread): that is what makes "is this request still current, then touch the queue" atomic.
 */
class SpotifyQueuePlayback(
    private val resolver: SpotifyTrackResolver,
    private val target: SpotifyQueueTarget,
    private val scope: CoroutineScope,
    private val random: Random = Random,
    private val memory: SpotifyQueueMemory? = null,
) : SpotifyPlayback {
    private val _summary = MutableStateFlow(SpotifyPlaybackSummary())
    val summary: StateFlow<SpotifyPlaybackSummary> = _summary.asStateFlow()

    private var request: Job? = null

    // The tag of the source that still has tracks to queue.
    @Volatile
    private var feeding: String? = null

    init {
        spotifySourcePending = { feeding?.let { target.queueState.value.has(it) } == true }
    }

    override fun play(
        tracks: List<SpotifyTrack>,
        startIndex: Int,
        title: String?,
        shuffle: Boolean,
        then: List<SongItem>,
        source: String?,
        more: (suspend () -> List<SpotifyTrack>?)?,
    ) {
        request?.cancel()
        _summary.value = SpotifyPlaybackSummary(title)
        if (tracks.isEmpty()) {
            // Nothing of Spotify's to match: what follows the source is all there is to play.
            if (then.isNotEmpty()) target.start(then, title, shuffle)
            return
        }
        val start = startIndex.coerceIn(tracks.indices)
        val queueAtRequest = target.queueState.value
        request =
            scope.launch {
                guarded {
                    // Marks this request's queue entries, so a queue started elsewhere is never mistaken for it.
                    val tag = "$QUEUE_SOURCE_PREFIX${random.nextLong()}"
                    val before = ArrayDeque(tracks.subList(0, start))
                    val after = ArrayDeque(tracks.subList(start, tracks.size))
                    feed(tag, before, after, more, then, source, Start(title, shuffle, queueAtRequest))
                }
            }
    }

    /**
     * Goes on with the source the last run of the app was feeding from, once the player has brought that queue
     * back: the source is read again and what the queue does not have of it follows as it would have. Nothing
     * happens when no source was left unfinished, when the player comes back with another queue, or when the
     * source no longer has any of the queued songs. Called once, when the app starts.
     */
    fun resume() {
        val memory = memory ?: return
        if (request != null) return
        val kept = memory.read().split('\n', limit = 2)
        if (kept.size != 2) return
        val (tag, source) = kept
        // From now on, so the player adds nothing of its own behind a source that is about to go on.
        feeding = tag
        YtLogger.d(TAG, "A queue of $source was left unfinished: waiting for the player to bring it back")
        request = scope.launch { guarded { resume(memory, tag, source) } }
    }

    private suspend fun resume(
        memory: SpotifyQueueMemory,
        tag: String,
        source: String,
    ) {
        try {
            // The player brings its queue back a moment after it starts; any other queue ends this.
            val restored = target.queueState.first { it.entries.isNotEmpty() }
            if (!restored.has(tag)) {
                YtLogger.d(TAG, "Not going on with $source: the player came back with another queue of ${restored.entries.size} songs")
                return forget(tag)
            }
            val content = asked({ target.queueState.value.has(tag) }) { memory.content(source) } ?: return forget(tag)
            val queue = target.queueState.value
            val left = remainderOf(content.tracks, queue.tagged(tag).songIds(queue), resolver.links().first(), target.shuffleEnabled.value)
            if (left == null) {
                YtLogger.d(TAG, "Not going on with $source: none of its ${content.tracks.size} tracks is among the ${queue.tagged(tag).size} queued songs")
                return forget(tag)
            }
            YtLogger.d(TAG, "Going on with $source: ${left.before.size} tracks before the queued ones, ${left.after.size} after")
            val queued = queue.entries.mapTo(hashSetOf()) { it.song.id }
            feed(tag, ArrayDeque(left.before), ArrayDeque(left.after), null, content.then.filterNot { it.id in queued }, source, start = null)
        } finally {
            if (feeding == tag) feeding = null
        }
    }

    /** How a queue is started: absent for one that is already playing, see [resume]. */
    private class Start(
        val title: String?,
        val shuffle: Boolean,
        val queueAtRequest: MusicQueueState,
    )

    override fun playNext(tracks: List<SpotifyTrack>) {
        scope.launch {
            guarded {
                val songs = tracks.chunked(WINDOW).flatMap { resolveCounted(it) ?: return@guarded }
                if (songs.isNotEmpty()) target.playNext(songs)
            }
        }
    }

    override fun addToQueue(tracks: List<SpotifyTrack>) {
        scope.launch {
            guarded {
                tracks.chunked(WINDOW).forEach { chunk ->
                    val songs = resolveCounted(chunk) ?: return@guarded
                    if (songs.isNotEmpty()) target.addToQueue(songs)
                }
            }
        }
    }

    /**
     * Queues [after] ahead of the listener and [before] in front of the queued tracks, then [more] and at last
     * [then]. With [start] the first of [after] starts the queue; without, the queue tagged [tag] is playing.
     */
    private suspend fun feed(
        tag: String,
        before: ArrayDeque<SpotifyTrack>,
        after: ArrayDeque<SpotifyTrack>,
        more: (suspend () -> List<SpotifyTrack>?)?,
        then: List<SongItem>,
        source: String?,
        start: Start?,
    ) {
        var nextPage = more
        var started = start == null
        // For the log under [QUEUE_TAG]: where each track sits in the source, as far as the source is known.
        val positions = HashMap<String, Int>()
        (before + after).forEachIndexed { index, track -> positions[track.uri] = index }
        // The same for the songs queued, by YouTube id: where in the source each of them comes from.
        val places = HashMap<String, Int>()
        trace { "source of ${positions.size} tracks, ${before.size} before the first, more pages ${more != null}, shuffle asked ${start?.shuffle}" }
        // The track the listener asked for, until it is found or passed over.
        var asked = start != null
        // Whether the last round found shuffle on, and the tracks that were queued in order before it went on.
        var wasShuffled = start?.shuffle ?: target.shuffleEnabled.value
        var queuedInOrder = emptySet<Long>()
        try {
            while (before.isNotEmpty() || after.isNotEmpty() || nextPage != null) {
                var low = true
                var shuffled = false
                if (started) {
                    // In order, the tracks ahead wait for the listener; the ones before the tapped track
                    // and a shuffled source do not.
                    val (state, shuffleOn) =
                        combine(target.queueState, target.shuffleEnabled, ::Pair).first { (queue, on) ->
                            !queue.has(tag) || on || queue.upcoming(tag) < LOW_WATER || before.isNotEmpty()
                        }
                    if (!state.has(tag)) return forget(tag)
                    low = state.upcoming(tag) < LOW_WATER
                    shuffled = shuffleOn
                    // Shuffle went on over a queue fed in order: the tracks ahead are the neighbours of the one
                    // playing. What is drawn from the rest of the source is mixed in among them, see below.
                    if (shuffled && !wasShuffled) queuedInOrder = state.upcomingKeys(tag)
                    wasShuffled = shuffled
                }
                val current = {
                    val queue = target.queueState.value
                    if (start == null || started) queue.has(tag) else !queue.replacedSince(start.queueAtRequest)
                }
                // A shuffled source is drawn from as a whole, so all its pages are read before the next draw.
                do {
                    val page = nextPage?.takeIf { shuffled || (low && after.isEmpty()) } ?: break
                    val loaded = asked(current, page)
                    if (loaded == null) {
                        nextPage = null
                    } else {
                        after += loaded
                        loaded.forEach { positions.getOrPut(it.uri) { positions.size } }
                        trace { "page of ${loaded.size} joined: ${positions.size} known" }
                    }
                } while (shuffled && current())
                if (!started && after.isEmpty()) return
                val earlier = started && !shuffled && !(low && after.isNotEmpty())
                val batch =
                    when {
                        // One track at a time until something plays, so the tapped track never waits for its neighbours.
                        !started -> {
                            listOf(after.removeFirst())
                        }

                        shuffled -> {
                            List(minOf(WINDOW, before.size + after.size)) {
                                val index = random.nextInt(before.size + after.size)
                                if (index < before.size) before.removeAt(index) else after.removeAt(index - before.size)
                            }
                        }

                        // The nearest first, so "previous" works as soon as possible.
                        earlier -> {
                            List(minOf(WINDOW, before.size)) { before.removeLast() }.asReversed()
                        }

                        else -> {
                            List(minOf(WINDOW, after.size)) { after.removeFirst() }
                        }
                    }
                trace {
                    val kind =
                        when {
                            !started -> "first"
                            shuffled -> "shuffled"
                            earlier -> "earlier"
                            else -> "ahead"
                        }
                    "batch $kind at ${batch.map { positions[it.uri] }} of ${positions.size}, ${before.size + after.size} left, shuffle ${target.shuffleEnabled.value}"
                }
                val resolved = resolvePaired(batch)
                if (resolved == null) {
                    YtLogger.w(TAG, "Feeding stopped: YouTube Music answered for none of ${batch.size} tracks")
                    return
                }
                val songs = resolved.map { it.second.copy(queueSourceTitle = tag) }
                resolved.forEach { (track, song) -> positions[track.uri]?.let { places[song.id] = it } }
                // Without a word, the next track starting in its place looks like the wrong song playing.
                if (asked && songs.isEmpty()) SpotifyNotices.show(SpotifyNotice.NO_MATCH)
                asked = false
                if (songs.isEmpty()) continue
                currentCoroutineContext().ensureActive()
                val queue = target.queueState.value
                if (start != null && !started) {
                    if (queue.replacedSince(start.queueAtRequest)) return
                    feeding = tag
                    target.start(songs, start.title, start.shuffle)
                    withTimeoutOrNull(START_TIMEOUT) {
                        target.queueState.first { it.has(tag) }
                        if (start.shuffle) target.shuffleEnabled.first { it }
                    } ?: return
                    started = true
                    // Kept from here: a queue that never started is not one to go on with.
                    memory?.write(source?.let { "$tag\n$it" }.orEmpty())
                } else {
                    if (!queue.has(tag)) return forget(tag)
                    val known = queue.tagged(tag)
                    target.addToQueue(songs)
                    // Without this the next round would read the queue from before the append and feed again.
                    val grown = withTimeoutOrNull(APPEND_TIMEOUT) { target.queueState.first { it.tagged(tag) != known } } ?: return
                    if (shuffled) {
                        // Appended, the tracks drawn at random would all wait behind the ones queued in order, and the
                        // listener would hear the tapped track's neighbours first. Each takes a place of its own
                        // among the tracks still to play, for as long as one of those neighbours is among them.
                        val order = grown.withMixedIn(tag, grown.tagged(tag) - known.toSet(), queuedInOrder, random)
                        if (order != null && target.reorder(order)) {
                            withTimeoutOrNull(APPEND_TIMEOUT) { target.queueState.first { state -> state.entries.map { it.key } == order } }
                        }
                        trace { "next up at ${target.queueState.value.nextUp(tag, places)}${if (order != null) ", mixed in" else ""}" }
                    }
                    if (earlier && !target.shuffleEnabled.value) {
                        val order = grown.withInFront(tag, grown.tagged(tag) - known.toSet())
                        if (target.reorder(order)) {
                            withTimeoutOrNull(APPEND_TIMEOUT) { target.queueState.first { state -> state.entries.map { it.key } == order } }
                        } else {
                            // Nothing to wait for: the tracks stay where the player appended them, after the queued ones.
                            YtLogger.w(TAG, "The player refused to move ${songs.size} earlier tracks in front")
                        }
                    }
                }
            }
            // The source has given all it has: what follows it is queued behind it, once, while the queue is still this one.
            if (started && then.isNotEmpty() && target.queueState.value.has(tag)) target.addToQueue(then.map { it.copy(queueSourceTitle = tag) })
            forget(tag)
        } finally {
            if (feeding == tag) feeding = null
        }
    }

    /**
     * What the feeder does with a source, by position in it and never by name: which tracks it queues, in which
     * mode, and what it knows of the source at that moment. Under its own tag, for reports on the order a
     * list plays in: `adb logcat -s MeldSpotifyQueue`.
     */
    private inline fun trace(message: () -> String) = YtLogger.d(QUEUE_TAG, message())

    /** The source this feeder was on is finished or is no longer the queue: there is nothing to go on with. */
    private fun forget(tag: String) {
        val memory = memory ?: return
        if (memory.read().startsWith("$tag\n")) memory.write("")
    }

    /**
     * What [ask] answers, the next page of a source or a source read again: asked again after a growing pause
     * while it fails. Null when it answers that there is nothing, or the queue is no longer [current].
     */
    private suspend fun <T : Any> asked(
        current: () -> Boolean,
        ask: suspend () -> T?,
    ): T? {
        var pause = RETRY_PAUSE
        while (true) {
            try {
                return ask()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                YtLogger.e(TAG, "Spotify source failed, asking again in $pause", e)
            }
            delay(pause)
            if (!current()) return null
            pause = minOf(pause * 2, MAX_RETRY_PAUSE)
        }
    }

    /** The matched songs in order, or null when YouTube answered for none of [batch] and it is pointless to go on. */
    private suspend fun resolveCounted(batch: List<SpotifyTrack>): List<SongItem>? = resolvePaired(batch)?.map { it.second }

    /** [resolveCounted] with the track each song was matched to. */
    private suspend fun resolvePaired(batch: List<SpotifyTrack>): List<Pair<SpotifyTrack, SongItem>>? {
        if (batch.isEmpty()) return emptyList()
        val results = batch.zip(resolver.resolveAll(batch))

        fun tracksWhere(predicate: (SpotifyResolution) -> Boolean) = results.filter { predicate(it.second) }.map { it.first }
        _summary.update { summary ->
            summary.copy(
                unavailable = summary.unavailable + tracksWhere { it is SpotifyResolution.NoMatch },
                failed = summary.failed + tracksWhere { it is SpotifyResolution.Failed },
                lowConfidence = summary.lowConfidence + tracksWhere { it is SpotifyResolution.Matched && it.lowConfidence },
            )
        }
        if (results.all { it.second is SpotifyResolution.Failed }) return null
        return results.mapNotNull { (track, resolution) -> (resolution as? SpotifyResolution.Matched)?.let { track to it.song } }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            YtLogger.e(TAG, "Spotify playback stopped", e)
            _summary.update { it.copy(error = e) }
        }
    }

    private companion object {
        const val TAG = "MeldSpotifyPlayback"
        const val QUEUE_TAG = "MeldSpotifyQueue"
        const val WINDOW = 10
        const val LOW_WATER = 4
        val START_TIMEOUT = 30.seconds
        val APPEND_TIMEOUT = 5.seconds
        val RETRY_PAUSE = 2.seconds
        val MAX_RETRY_PAUSE = 60.seconds
    }
}

private fun MusicQueueState.tagged(tag: String): List<Long> = entries.filter { it.song.queueSourceTitle == tag }.map { it.key }

private fun List<Long>.songIds(queue: MusicQueueState): List<String> {
    val songs = queue.entries.associate { it.key to it.song.id }
    return mapNotNull(songs::get)
}

/** What a source still has to give to a queue that holds part of it. */
internal class SourceRemainder(
    /** The tracks that go in front of the queued ones, in the source's order. */
    val before: List<SpotifyTrack>,
    /** The tracks that follow the queued ones. */
    val after: List<SpotifyTrack>,
)

/**
 * What of [tracks], a source in its own order, the queue does not have yet. [queued] are the songs of the
 * source in the queue, in the queue's order, and [links] the YouTube song each Spotify track was matched to.
 *
 * A queue that follows the source's order is one played from a track on: what comes after its last song
 * follows, what comes before its first goes in front. A queue in any other order, and a [shuffled] one, takes
 * every track it does not have. Null when none of the queued songs is a track of the source: the source
 * changed, or its tracks were matched anew, and there is no telling where the queue stands in it.
 */
internal fun remainderOf(
    tracks: List<SpotifyTrack>,
    queued: List<String>,
    links: Map<String, String?>,
    shuffled: Boolean,
): SourceRemainder? {
    val places = HashMap<String, Int>()
    tracks.forEachIndexed { index, track -> links[track.id]?.let { if (it !in places) places[it] = index } }
    val there = queued.mapNotNull(places::get)
    if (there.isEmpty()) return null
    val inOrder = !shuffled && there.zipWithNext().all { (a, b) -> a < b }
    if (inOrder) return SourceRemainder(tracks.subList(0, there.first()), tracks.subList(there.last() + 1, tracks.size))
    val has = there.toSet()
    return SourceRemainder(emptyList(), tracks.filterIndexed { index, _ -> index !in has })
}

/** The entries of [tag] still to play. */
private fun MusicQueueState.upcomingKeys(tag: String): Set<Long> =
    entries.drop(currentIndex + 1).filter { it.song.queueSourceTitle == tag }.mapTo(hashSetOf()) { it.key }

/**
 * The entry keys with [added], the entries just appended, each moved to a place of its own among the entries of
 * [tag] still to play. Null when none of [queuedInOrder] is still to play: there is nothing left to mix with, and
 * the entries stay where they were appended.
 */
private fun MusicQueueState.withMixedIn(
    tag: String,
    added: List<Long>,
    queuedInOrder: Set<Long>,
    random: Random,
): List<Long>? {
    if (added.isEmpty()) return null
    val new = added.toSet()
    val order = entries.map { it.key }.filterNot { it in new }.toMutableList()
    val source = entries.filter { it.song.queueSourceTitle == tag && it.key !in new }.mapTo(hashSetOf()) { it.key }
    val from = order.indexOf(entries.getOrNull(currentIndex)?.key) + 1
    val ahead = (from until order.size).filter { order[it] in source }
    if (ahead.none { order[it] in queuedInOrder }) return null
    val first = ahead.first()
    var end = ahead.last() + 1
    added.forEach { key ->
        order.add(random.nextInt(first, end + 1), key)
        end++
    }
    return order
}

/** For the log: where in the source the next ten songs of [tag] to play come from. */
private fun MusicQueueState.nextUp(
    tag: String,
    places: Map<String, Int>,
): List<Int?> =
    entries
        .drop(currentIndex + 1)
        .filter { it.song.queueSourceTitle == tag }
        .take(10)
        .map { places[it.song.id] }

private fun MusicQueueState.has(tag: String): Boolean = entries.any { it.song.queueSourceTitle == tag }

private fun MusicQueueState.upcoming(tag: String): Int = entries.drop(currentIndex + 1).count { it.song.queueSourceTitle == tag }

/** The positions of [entryKeys] in the queue: an order by key as the order by index the players take. */
fun MusicQueueState.indicesOf(entryKeys: List<Long>): List<Int> {
    val indices = entries.withIndex().associate { it.value.key to it.index }
    return entryKeys.mapNotNull(indices::get)
}

/** The entry keys with [keys] moved in front of the first other entry tagged [tag]. */
private fun MusicQueueState.withInFront(
    tag: String,
    keys: List<Long>,
): List<Long> {
    val rest = entries.map { it.key } - keys.toSet()
    val first = entries.firstOrNull { it.song.queueSourceTitle == tag && it.key !in keys }?.key
    return rest.toMutableList().apply { addAll(indexOf(first).coerceAtLeast(0), keys) }
}

/** True when another queue was started in the meantime. Entry keys survive every edit except a replacement. */
private fun MusicQueueState.replacedSince(before: MusicQueueState): Boolean {
    val keys = before.entries.mapTo(hashSetOf()) { it.key }
    return keys.isNotEmpty() && entries.isNotEmpty() && entries.none { it.key in keys }
}
