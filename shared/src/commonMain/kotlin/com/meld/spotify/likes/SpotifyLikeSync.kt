package com.meld.spotify.likes

import com.meld.db.SpotifyLikeDao
import com.meld.db.SpotifyLikeOutboxEntity
import com.meld.db.SpotifyLikedTrackEntity
import com.meld.db.SpotifyMatchDao
import com.meld.db.SpotifyMatchEntity
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyNotice
import com.meld.spotify.SpotifyNotices
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.match.CandidateKind
import com.meld.spotify.match.MatchCandidate
import com.meld.spotify.match.MatchConfidence
import com.meld.spotify.match.MatchQuery
import com.meld.spotify.match.ScoredCandidate
import com.meld.spotify.match.SearchScope
import com.meld.spotify.match.TrackMatcher
import com.meld.spotify.match.buildSearchPlan
import com.meld.spotify.playback.SpotifyResolution
import com.meld.spotify.playback.SpotifyTrackResolver
import com.meld.spotify.playback.toTrack
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What the last "sync now" came to. */
sealed interface SpotifyLikeSyncResult {
    /** Every direction that is switched on went through; [sent] likes and un-likes reached Spotify. */
    data class Done(
        val sent: Int,
    ) : SpotifyLikeSyncResult

    data class Failed(
        val error: SpotifyError,
    ) : SpotifyLikeSyncResult
}

/**
 * [importTotal] is 0 unless Spotify likes are being looked up on YouTube. [syncedAt] is when every direction
 * that is switched on last went through, 0 before the first time. [result] is null until "sync now" has run
 * and while it runs.
 */
data class SpotifyLikeSyncStatus(
    val pending: Int = 0,
    val notFound: Int = 0,
    val syncedAt: Long = 0,
    val syncing: Boolean = false,
    val importDone: Int = 0,
    val importTotal: Int = 0,
    val result: SpotifyLikeSyncResult? = null,
)

/**
 * Keeps the app's liked songs and the Spotify Liked Songs of the connected account in step.
 *
 * To Spotify: every like or un-like the user makes is written to the outbox table first and leaves it
 * only when Spotify has confirmed it, so being offline, rate limited, signed out or killed loses nothing.
 *
 * From Spotify: a three-way comparison against the tracks remembered from the last look. A track new
 * on Spotify is liked here, a remembered track gone from Spotify is un-liked here, and everything else
 * is left alone. So a song is never un-liked because Spotify does not list it, only because it stopped
 * listing it, and only after a complete read of the list.
 *
 * Both tables belong to one account: they are emptied on sign-out and when another account signs in.
 */
class SpotifyLikeSync(
    private val dao: SpotifyLikeDao,
    private val matches: SpotifyMatchDao,
    private val remote: SpotifyLikesRemote,
    private val resolver: SpotifyTrackResolver,
    private val local: LocalLikes,
    private val connection: SpotifyConnection,
    private val settings: () -> Settings,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onSpotifyChanged: suspend (added: List<SpotifyTrack>, removedIds: Set<String>) -> Unit = { _, _ -> },
    private val logger: (String) -> Unit = {},
    // What the order of the liked songs is built from, whenever the remembered liked tracks change.
    private val onLikeOrder: (SpotifyLikeOrderData) -> Unit = {},
) {
    // Held for one outbox entry at a time, so a new intent never waits for more than one request.
    private val outboxLock = Mutex()
    private val pullLock = Mutex()
    private val manualLock = Mutex()
    private val intents = Channel<Pair<String, Boolean>>(Channel.UNLIMITED)
    private val flushRequests = Channel<Unit>(Channel.CONFLATED)
    private val mutableStatus = MutableStateFlow(SpotifyLikeSyncStatus())
    private val mutableLikedIds = MutableStateFlow(emptySet<String>())

    // The songs being un-liked because Spotify said so. Upstream reports those un-likes back as votes; taken as the
    // user's, one could wait in the outbox and later remove a track the user has liked again on Spotify.
    @Volatile
    private var removing = emptySet<String>()

    // The likes and un-likes Spotify has taken since the app started.
    @Volatile
    private var sent = 0

    // While [importPending] is at work.
    @Volatile
    private var importing = false

    // What [onLikeOrder] was last told, for [orderReport].
    @Volatile
    private var published = SpotifyLikeOrderData()

    val status: StateFlow<SpotifyLikeSyncStatus> = mutableStatus.asStateFlow()

    /** The Spotify ids of the tracks known to be in the Liked Songs. */
    val likedIds: StateFlow<Set<String>> = mutableLikedIds.asStateFlow()

    /** Everything started here is idle between events: suspended on a channel, a flow or a timer. */
    fun start() {
        LocalVotes.listener = { id, liked -> if (liked || id !in removing) intents.trySend(id to liked) }
        scope.launch {
            for ((id, liked) in intents) {
                guarded { record(id, liked) }
                flushRequests.trySend(Unit)
            }
        }
        scope.launch { flushWithRetries() }
        scope.launch { connection.state.collectLatest { state -> guarded { follow(state) } } }
    }

    /** The user's "sync now", also called when a switch is turned on. */
    fun syncNow() {
        scope.launch { guarded { sync() } }
    }

    /**
     * Runs the directions that are switched on, and no other. To Spotify: the songs it did not have are looked
     * for again and everything waiting is sent. From Spotify: the Liked Songs are read again. The status is
     * [SpotifyLikeSyncStatus.syncing] meanwhile and holds the outcome afterwards.
     */
    internal suspend fun sync() {
        if (!manualLock.tryLock()) return
        var result: SpotifyLikeSyncResult? = null
        mutableStatus.update { it.copy(syncing = true, result = null) }
        try {
            val sentBefore = sent
            val push = canPush()
            val pull = canPull()
            var error: SpotifyError? = null
            if (push) {
                dao.retryNotFound()
                error = flush()
                // What is left is the background sender's, with its waits between attempts.
                if (error != null) flushRequests.trySend(Unit)
            }
            if (pull) pull(force = true) { error = error ?: it }
            if (!push && !pull) return
            val failure = error
            if (failure == null) settings().meldSpotifyLikesSyncedAt = now()
            result = failure?.let(SpotifyLikeSyncResult::Failed) ?: SpotifyLikeSyncResult.Done(sent - sentBefore)
        } finally {
            manualLock.unlock()
            val syncedAt = settings().meldSpotifyLikesSyncedAt
            mutableStatus.update { it.copy(syncing = false, result = result, syncedAt = syncedAt) }
        }
    }

    private suspend fun follow(state: SpotifyConnectionState) {
        if (!adopt(state)) {
            if (state is SpotifyConnectionState.Connected) awaitProfile()
            return
        }
        flushRequests.trySend(Unit)
        while (true) {
            guarded { pull() }
            delay(PULL_INTERVAL)
        }
    }

    /**
     * Makes the stored data that of the account in [state]: what belonged to another account, or to the one
     * that signed out, is dropped first. Likes in the app are never touched. Returns true when there is an
     * account to sync with.
     */
    internal suspend fun adopt(state: SpotifyConnectionState): Boolean {
        val prefs = settings()
        val id = (state as? SpotifyConnectionState.Connected)?.id
        val leaves = state == SpotifyConnectionState.Disconnected || (id != null && id != prefs.meldSpotifyLikesAccount)
        if (leaves && prefs.meldSpotifyLikesAccount.isNotBlank()) forgetAccount()
        if (id != null) prefs.meldSpotifyLikesAccount = id
        // Someone who never connected Spotify does not even open the database.
        if (prefs.meldSpotifyLikesAccount.isNotBlank()) publish()
        return id != null
    }

    /** A session from before the id was stored, or a profile that could not be read: asked for until the state changes. */
    private suspend fun awaitProfile(): Nothing {
        while (true) {
            connection.refresh()
            delay(PROFILE_RETRY)
        }
    }

    private suspend fun forgetAccount() {
        outboxLock.withLock { dao.clear() }
        settings().run {
            meldSpotifyLikesAccount = ""
            meldSpotifyLikesFingerprint = ""
            meldSpotifyLikesSyncedAt = 0
        }
        mutableStatus.update { it.copy(result = null) }
        publish()
    }

    /** The connected account, once this class has taken it over; null while its data may still be someone else's. */
    private fun activeAccount(): String? =
        (connection.state.value as? SpotifyConnectionState.Connected)?.id?.takeIf { it == settings().meldSpotifyLikesAccount }

    private fun canPush() = settings().meldSpotifyLikesPush && activeAccount() != null

    private fun canPull() = settings().meldSpotifyLikesPull && activeAccount() != null

    /**
     * Notes that [youtubeId] should be liked, or not, on Spotify. Recorded while the session is expired
     * too, as the same account may sign in again; not without an account, and not while the listener has
     * Spotify switched off in Meld: what they like then is meant to stay in Meld.
     */
    internal suspend fun record(
        youtubeId: String,
        liked: Boolean,
    ) {
        val prefs = settings()
        if (!prefs.meldSpotifyLikesPush || prefs.meldSpotifyLikesAccount.isBlank()) return
        if (connection.state.value is SpotifyConnectionState.Paused) return
        outboxLock.withLock {
            val existing = dao.outboxEntry(youtubeId)
            if (existing?.liked == true && !liked && likedTargets(youtubeId).isEmpty()) {
                // Liked and un-liked before anything was sent, and Spotify does not have it: nothing to send.
                dao.deleteOutboxEntry(youtubeId)
            } else if (existing == null || existing.liked != liked || existing.notFound) {
                dao.putOutboxEntry(SpotifyLikeOutboxEntity(youtubeId, liked, notFound = false, createdAt = now()))
            }
        }
        publish()
    }

    /** Sends what can be sent. Returns the error that stopped it; the entry it stopped at, and those after it, stay. */
    internal suspend fun flush(): SpotifyError? {
        val error =
            try {
                while (outboxLock.withLock { sendNext() }) publish()
                null
            } catch (error: SpotifyError) {
                logger("Liked songs not sent: ${error.message}")
                error
            }
        publish()
        return error
    }

    private suspend fun sendNext(): Boolean {
        if (!canPush()) return false
        val entry = dao.nextOutboxEntry() ?: return false
        val youtubeId = entry.youtubeId
        if (entry.liked) {
            val known = matches.getByYoutubeId(youtubeId).filter { it.isTrusted }
            val alreadyLiked = dao.likedTracksOf(youtubeId).isNotEmpty() || known.any { dao.likedTrack(it.spotifyId) != null }
            // A song no longer liked here has nothing to send: its un-like replaced this entry or was never the user's.
            val song = local.song(youtubeId)?.takeUnless { it.isLocal }
            if (song != null && !alreadyLiked) {
                val track = known.firstOrNull()?.toTrack() ?: findOnSpotify(song)
                if (track == null) {
                    dao.markNotFound(youtubeId)
                    return true
                }
                remote.addToLibrary(listOf(track.uri))
                sent++
                dao.putLikedTracks(
                    listOf(SpotifyLikedTrackEntity(track.id, youtubeId, pending = false, addedAt = now(), origin = LikeOrigin.ANCHOR)),
                )
                onSpotifyChanged(listOf(track), emptySet())
            }
        } else {
            val targets = likedTargets(youtubeId)
            if (targets.isNotEmpty()) {
                remote.removeFromLibrary(targets.map { TRACK_URI + it })
                sent++
                dao.deleteLikedTracks(targets)
                onSpotifyChanged(emptyList(), targets.toSet())
            }
        }
        dao.deleteOutboxEntry(youtubeId)
        return true
    }

    /**
     * The Spotify tracks liked for [youtubeId], as far as Meld knows. Single, album and deluxe releases can
     * share one video, so there may be several; an un-like removes them all, or the next read would like the song again.
     */
    private suspend fun likedTargets(youtubeId: String): List<String> {
        val matched = matches.getByYoutubeId(youtubeId).filter { it.isTrusted && dao.likedTrack(it.spotifyId) != null }
        return (dao.likedTracksOf(youtubeId).map { it.spotifyId } + matched.map { it.spotifyId }).distinct()
    }

    /**
     * The Spotify track [song] stands for, for anything that writes it to the user's Spotify account: the match
     * already trusted for it, else a search. Null when Spotify has no confident match.
     */
    suspend fun spotifyTrackFor(song: SongItem): SpotifyTrack? =
        matches.getByYoutubeId(song.id).firstOrNull { it.isTrusted }?.toTrack() ?: findOnSpotify(song)

    /**
     * The matcher run the other way round: the YouTube song is the query and Spotify's search results are
     * the candidates. Only a HIGH match is accepted, because a wrong one lands in the user's Spotify library.
     */
    private suspend fun findOnSpotify(bare: SongItem): SpotifyTrack? {
        val song = resolver.complete(bare)
        val query =
            MatchQuery(
                title = song.title,
                artists = song.artists.map { it.name },
                album = song.album?.name,
                durationMs = song.duration?.times(1000),
                explicit = true.takeIf { song.isExplicit },
            )
        // The exact title first, then the title without its "(feat. ...)" and version notes: Spotify's search
        // often has nothing for the first when YouTube and Spotify write the title differently.
        val texts = buildSearchPlan(query, includeIsrc = false).filter { it.scope == SearchScope.SONGS }.map { it.text }.distinct()
        var tracks = emptyList<SpotifyTrack>()
        var best: ScoredCandidate? = null
        for (text in texts) {
            tracks = remote.searchTracks(text).filter { it.playable != false }
            val candidates =
                tracks.map {
                    MatchCandidate(
                        id = it.id,
                        title = it.name,
                        artists = it.artists.map(SpotifyArtist::name),
                        album = it.album?.name,
                        durationMs = it.durationMs,
                        explicit = it.explicit,
                        kind = CandidateKind.SONG,
                    )
                }
            val top = TrackMatcher.best(query, candidates)
            logger(
                "Lookup \"$text\" (${query.durationMs?.div(1000)}s): ${tracks.size} tracks, best " +
                    (top?.let { "\"${it.candidate.title}\" ${it.candidate.durationMs?.div(1000)}s ${it.score.confidence}" } ?: "none"),
            )
            best = top?.takeIf { it.score.confidence == MatchConfidence.HIGH }
            if (best != null) break
        }
        if (best == null) return null
        val track = tracks.first { it.id == best.candidate.id }
        val time = now()
        // Never replaces the video chosen for this track when it was played, nor a manual override.
        matches.insertIfAbsent(
            SpotifyMatchEntity(
                spotifyId = track.id,
                youtubeId = song.id,
                score = best.score.total,
                confidence = MatchConfidence.HIGH,
                isManualOverride = false,
                matcherVersion = TrackMatcher.VERSION,
                createdAt = time,
                updatedAt = time,
                title = track.name,
                artists = track.artists.map { it.name },
                album = track.album?.name,
                durationMs = track.durationMs.takeIf { it > 0 },
                explicit = true.takeIf { track.explicit },
                isrc = track.isrc,
            ),
        )
        return track
    }

    /**
     * Reads the Liked Songs and applies what changed there. Returns false when it did not run or Spotify
     * could not be read to the end; then nothing was un-liked. Without [force], a list whose size and
     * first page are those of the last complete read is not read further, and a read already running is
     * not waited for. [onError] gets what Spotify answered when it could not be read.
     */
    internal suspend fun pull(
        force: Boolean = false,
        onError: (SpotifyError) -> Unit = {},
    ): Boolean {
        if (!canPull()) return false
        if (force) {
            pullLock.lock()
        } else if (!pullLock.tryLock()) {
            return false
        }
        mutableStatus.update { it.copy(syncing = true) }
        try {
            val prefs = settings()
            if (force) dao.retryUnmatchedLikedTracks()
            var page = remote.likedSongs(0)
            val total = page.total
            val fingerprint = "$FINGERPRINT_VERSION|$total:" + page.items.joinToString(",") { it.uri.orEmpty() }
            if (force || fingerprint != prefs.meldSpotifyLikesFingerprint || dao.pendingLikedTrackCount() > 0) {
                val items = page.items.toMutableList()
                while (true) {
                    page = remote.likedSongs(page.nextOffset ?: break)
                    items += page.items
                }
                // In Spotify's order, newest first. A null track is an entry that cannot be played.
                val tracks = LinkedHashMap<String, SpotifyTrack?>()
                val dates = HashMap<String, Long>()
                var newerDate = Long.MAX_VALUE
                var identified = true
                items.forEach { item ->
                    val uri = item.uri ?: item.track?.uri
                    when {
                        uri == null -> identified = false
                        uri.startsWith(TRACK_URI) -> {
                            val id = uri.removePrefix(TRACK_URI)
                            tracks[id] = item.track
                            // Spotify dates to the second and many likes can share one; the list itself says which
                            // came later, so each date is kept just below the one above it.
                            item.addedAt?.let(::epochMillisOrNull)?.let { at ->
                                newerDate = minOf(at + 999, newerDate - 1)
                                dates[id] = newerDate
                            }
                        }
                    }
                }
                val remembered = dao.likedTracks()
                // Whole means every entry Spotify counts was read and named, and the list did not change meanwhile.
                // An empty answer against a remembered library is taken for a failure, not for a clear-out.
                val whole =
                    identified && total != null && page.total == total && items.size == total &&
                        (tracks.isNotEmpty() || remembered.isEmpty())
                val rememberedIds = remembered.mapTo(hashSetOf()) { it.spotifyId }
                dao.insertLikedTracks(
                    tracks.keys.filter { it !in rememberedIds }.map { SpotifyLikedTrackEntity(it, null, pending = true, addedAt = dates[it]) },
                )
                dao.setLikedTrackDates(remembered.mapNotNull { row -> dates[row.spotifyId]?.takeIf { it != row.addedAt }?.let { row.spotifyId to it } }.toMap())
                if (whole) unlikeRemoved(remembered.filter { it.spotifyId !in tracks })
                publish()
                importing = true
                val imported =
                    try {
                        importPending(tracks, dates)
                    } finally {
                        importing = false
                    }
                // The tracks that are left may stay for long, or for good: the order is worked out without them.
                if (!imported) publishLiked()
                if (whole && imported) prefs.meldSpotifyLikesFingerprint = fingerprint
            }
            prefs.meldSpotifyLikesSyncedAt = now()
            return true
        } catch (error: SpotifyError) {
            logger("Liked songs not read: ${error.message}")
            onError(error)
            return false
        } finally {
            pullLock.unlock()
            val syncedAt = settings().meldSpotifyLikesSyncedAt
            mutableStatus.update { it.copy(syncing = false, importDone = 0, importTotal = 0, syncedAt = syncedAt) }
        }
    }

    /** [gone] were in the Liked Songs at the last look and are not any more: the user removed them on Spotify. */
    private suspend fun unlikeRemoved(gone: List<SpotifyLikedTrackEntity>) {
        if (gone.isEmpty()) return
        outboxLock.withLock {
            dao.deleteLikedTracks(gone.map { it.spotifyId })
            // Not while another liked Spotify track plays the same song, and never against an intent still to be sent.
            val keep = dao.likedTracks().mapNotNullTo(hashSetOf()) { it.youtubeId } + dao.outboxIds()
            val unlike = gone.mapNotNull { it.youtubeId }.filterNot { it in keep }.distinct()
            if (unlike.isEmpty()) return
            removing = unlike.toSet()
            try {
                local.remove(unlike)
            } finally {
                removing = emptySet()
            }
        }
    }

    /**
     * Finds the tracks not looked up yet on YouTube and likes the songs, a few at a time, from the oldest
     * like to the newest: upstream sends each like to YouTube Music in the order it gets them, and YouTube
     * lists them by when they arrived. Each batch is stored when done, so a stop continues where it was.
     * Returns false when tracks are left.
     */
    private suspend fun importPending(
        tracks: Map<String, SpotifyTrack?>,
        dates: Map<String, Long>,
    ): Boolean {
        val known = dao.likedTracks()
        // The first library brought in: its day is what tells the older likes from those made since.
        if (known.none { !it.pending } && settings().meldSpotifyLikesFirstImportAt == 0L) settings().meldSpotifyLikesFirstImportAt = now()
        val pending = known.filter { it.pending }.mapTo(hashSetOf()) { it.spotifyId }
        // Spotify lists the newest first.
        val todo = tracks.entries.filter { it.key in pending }.asReversed()
        if (todo.isEmpty()) return true
        mutableStatus.update { it.copy(importDone = 0, importTotal = todo.size) }
        var failed = false
        for (batch in todo.chunked(IMPORT_BATCH)) {
            currentCoroutineContext().ensureActive()
            if (!canPull()) return false
            val playable = batch.mapNotNull { (_, track) -> track?.takeIf { it.playable != false } }
            val resolved = playable.map { it.id }.zip(resolver.resolveAll(playable)).toMap()
            val failures = resolved.values.count { it is SpotifyResolution.Failed }
            if (failures > 0) failed = true
            // YouTube cannot be reached: the rest waits for the next run.
            if (failures == playable.size && playable.isNotEmpty()) return false
            val songs = mutableListOf<SongItem>()
            val rows = mutableListOf<SpotifyLikedTrackEntity>()
            batch.forEach { (id, _) ->
                val resolution = resolved[id]
                if (resolution is SpotifyResolution.Failed) return@forEach
                // A match that is merely playable is not sure enough to be liked in the user's name.
                val song = (resolution as? SpotifyResolution.Matched)?.takeUnless { it.lowConfidence }?.song
                if (song != null) songs += song
                val likedAt = dates[id]
                val origin =
                    when {
                        song == null -> LikeOrigin.UNKNOWN
                        // Liked on Spotify just now: wherever the list has the song, that is about the right place.
                        likedAt != null && now() - likedAt <= ANCHOR_WINDOW_MILLIS -> LikeOrigin.ANCHOR
                        // An old like of a song already liked here: the user's own like, or one another device of
                        // the account copied over. Only the shape of the whole list tells, once it is all in.
                        local.song(song.id) != null -> LikeOrigin.UNKNOWN
                        else -> LikeOrigin.COPIED
                    }
                rows += SpotifyLikedTrackEntity(id, song?.id, pending = false, addedAt = likedAt, origin = origin)
            }
            outboxLock.withLock {
                // An intent still to be sent says what the user wants for that song; a disliked song stays disliked.
                val skip = dao.outboxIds().toSet()
                local.add(songs.filterNot { it.id in skip || local.isDisliked(it.id) })
                dao.putLikedTracks(rows)
            }
            mutableStatus.update { it.copy(importDone = it.importDone + batch.size) }
            publishLiked()
        }
        return !failed
    }

    private var loggedShape = ""

    /** How many dated tracks [firstImportAt] last looked through without finding a library, so it does not look again. */
    private var firstImportSoughtIn = -1

    private suspend fun publishLiked() {
        var liked = dao.likedTracks()
        mutableLikedIds.value = liked.mapTo(hashSetOf()) { it.spotifyId }
        if (settings().meldSpotifyLikeOriginsVersion < ORIGINS_VERSION && !isComingIn(liked)) {
            // Told by older rules, which took a device that learns of likes late for one that copied them.
            dao.forgetLikedTrackOrigins()
            settings().meldSpotifyLikeOriginsVersion = ORIGINS_VERSION
            liked = dao.likedTracks()
        }
        // Before the origins are told: they are told by this day as well.
        val cameAt = firstImportAt(liked)
        val unsure = unsureDates(liked)
        if (resolveOrigins(liked, unsure)) liked = dao.likedTracks()
        val dates = HashMap<String, Long>()
        val origins = HashMap<String, Int>()
        liked.forEach { row ->
            val id = row.youtubeId ?: return@forEach
            val at = row.addedAt ?: return@forEach
            // Two liked tracks can be the same YouTube song: the later like counts, and the like that says most of the song's place.
            if (at > (dates[id] ?: Long.MIN_VALUE)) dates[id] = at
            if (row.origin > (origins[id] ?: LikeOrigin.UNKNOWN)) origins[id] = row.origin
        }
        // Placed by their date like any copy: where the list has them says nothing either.
        unsure.forEach { (id, at) ->
            if (id !in dates) {
                dates[id] = at
                origins[id] = LikeOrigin.COPIED
            }
        }
        val inUse = spotifyWasInUse(dates.values, cameAt)
        // What the order is worked out from, in numbers alone, for a report of an order that is wrong on someone's account.
        val shape =
            "Liked order: liked=${local.order().size} dated=${dates.size} unsure=${unsure.size} " +
                "copied=${origins.values.count { it == LikeOrigin.COPIED }} anchor=${origins.values.count { it == LikeOrigin.ANCHOR }} " +
                "own=${origins.values.count { it == LikeOrigin.OWN }} unknown=${dates.keys.count { (origins[it] ?: LikeOrigin.UNKNOWN) == LikeOrigin.UNKNOWN }} " +
                "waiting=${liked.count { it.pending }} cameIn=${if (cameAt > 0) "known" else "not known"} spotifyInUse=$inUse"
        if (shape != loggedShape) {
            loggedShape = shape
            logger(shape)
        }
        published = SpotifyLikeOrderData(dates, origins, inUse)
        onLikeOrder(published)
    }

    /**
     * Whether a library is still on its way in, so that upstream's list has not taken its shape yet. Not for the
     * sake of a few tracks: one whose lookup fails every time waits for good, and the order of all the others
     * would wait with it. Fewer than [BULK_RUN] are no library, once nothing is being looked up.
     */
    private fun isComingIn(liked: List<SpotifyLikedTrackEntity>): Boolean {
        val waiting = liked.count { it.pending }
        return waiting >= BULK_RUN || (waiting > 0 && importing)
    }

    /** The shape of the liked songs' order as it is now, for a bug report, see [likedOrderReport]. */
    suspend fun orderReport(appVersion: String): String {
        val liked = dao.likedTracks()
        val prefs = settings()
        return likedOrderReport(
            recency = local.order(),
            data = published,
            held = HeldLikes.likes,
            now = now(),
            firstImportAt = prefs.meldSpotifyLikesFirstImportAt,
            appVersion = appVersion,
            state =
                LikedOrderState(
                    tracks = liked.size,
                    waiting = liked.count { it.pending },
                    withoutSong = liked.count { !it.pending && it.youtubeId == null },
                    withoutDate = liked.count { it.addedAt == null },
                    syncedAt = prefs.meldSpotifyLikesSyncedAt,
                    push = prefs.meldSpotifyLikesPush,
                    pull = prefs.meldSpotifyLikesPull,
                    toYouTube = prefs.meldLikesToYouTube,
                ),
        )
    }

    /**
     * When this installation first brought a Spotify library in, 0 where no library was.
     *
     * It is noted in the settings when it happens, and the note can be lost while the liked tracks stay:
     * Android brings the database back to a device that is set up again, or to an app that is installed
     * again, and not the settings; a backup restored in the app carries the settings of another day. The
     * liked tracks are all known then, so nothing is ever brought in for the first time again and the note
     * would stay empty for good, and with it the order of whoever liked songs on YouTube before Meld came
     * ([spotifyWasInUse]). The day is then worked out from when the tracks were matched, which the database
     * holds, as it is for the installations that brought their library in before the note was kept, and
     * noted again.
     */
    private suspend fun firstImportAt(liked: List<SpotifyLikedTrackEntity>): Long {
        val noted = settings().meldSpotifyLikesFirstImportAt
        if (noted > 0) return noted
        // Tracks that still wait to be looked up are no reason to wait: a first library is noted by the run that
        // brings it in, before its first track, and the tracks that are in tell the day without the others.
        val dated = liked.filter { it.youtubeId != null && it.addedAt != null }
        // What the estimate last looked at: nothing new, nothing new to find.
        if (dated.size < BULK_RUN || dated.size == firstImportSoughtIn) return 0
        firstImportSoughtIn = dated.size
        val matchedAt = matches.getAll(dated.map { it.spotifyId }).associate { it.spotifyId to it.createdAt }
        val found = estimateFirstImport(dated.map { UnresolvedLike(it.youtubeId!!, it.addedAt!!, matchedAt[it.spotifyId]) }) ?: return 0
        settings().meldSpotifyLikesFirstImportAt = found
        logger("The day the library came in was not on record: told from the matches of ${dated.size} liked tracks")
        return found
    }

    /**
     * Spotify's date for the songs that are liked here and that no liked track stands for, by song: a track
     * whose match is not sure enough to like the song in the user's name is kept without one, and yet the
     * song of that match can be among the likes, an older version of Meld having liked it or the user. The
     * date is only used to place the song; nothing is liked, un-liked or sent on the strength of it.
     */
    private suspend fun unsureDates(liked: List<SpotifyLikedTrackEntity>): Map<String, Long> {
        val unmatched = liked.filter { it.youtubeId == null && !it.pending && it.addedAt != null }.associate { it.spotifyId to it.addedAt!! }
        if (unmatched.isEmpty()) return emptyMap()
        val likedHere = local.order().toSet()
        val dates = HashMap<String, Long>()
        matches.getAll(unmatched.keys.toList()).forEach { match ->
            val song = match.youtubeId?.takeIf { it in likedHere } ?: return@forEach
            val at = unmatched.getValue(match.spotifyId)
            if (at > (dates[song] ?: Long.MIN_VALUE)) dates[song] = at
        }
        return dates
    }

    /**
     * Tells the origin of the likes written before it was kept, once the whole library is in: a list still
     * being brought in has not taken its shape. True when rows were changed.
     */
    private suspend fun resolveOrigins(
        liked: List<SpotifyLikedTrackEntity>,
        unsure: Map<String, Long> = emptyMap(),
    ): Boolean {
        val unknown = liked.filter { it.origin == LikeOrigin.UNKNOWN && it.youtubeId != null && it.addedAt != null }
        if (unknown.isEmpty() || isComingIn(liked)) return false
        val dated = liked.filter { it.youtubeId != null && it.addedAt != null }
        val matchedAt = matches.getAll(dated.map { it.spotifyId }).associate { it.spotifyId to it.createdAt }

        fun SpotifyLikedTrackEntity.asLike() = UnresolvedLike(youtubeId!!, addedAt!!, matchedAt[spotifyId])
        val resolved =
            resolveLikeOrigins(
                recency = local.order(),
                unresolved = unknown.map { it.asLike() },
                // The songs dated without a liked track are Spotify likes in the list all the same, and part of its shape.
                dated = dated.mapTo(hashSetOf()) { it.youtubeId!! } + unsure.keys,
                copied = dated.filter { it.origin == LikeOrigin.COPIED }.mapTo(hashSetOf()) { it.youtubeId!! } + unsure.keys,
                // Noted when this installation brought its first library in; before that was kept, worked out.
                firstImportAt = settings().meldSpotifyLikesFirstImportAt.takeIf { it > 0 } ?: estimateFirstImport(dated.map { it.asLike() }),
            )
        resolved.forEach { (youtubeId, origin) -> dao.setLikedTrackOrigin(youtubeId, origin) }
        if (resolved.isNotEmpty()) logger("Told the origin of ${resolved.size} likes: ${resolved.values.groupingBy { it }.eachCount()}")
        return resolved.isNotEmpty()
    }

    /**
     * Likes or un-likes [track] on Spotify itself, for a row that shows a Spotify track: no lookup is needed,
     * the track is the one meant. With "Bring in Spotify likes" on, the next read likes its song in Meld too.
     */
    fun setLiked(
        track: SpotifyTrack,
        liked: Boolean,
    ) {
        scope.launch {
            try {
                val uri = TRACK_URI + track.id
                if (liked) {
                    remote.addToLibrary(listOf(uri))
                    dao.insertLikedTracks(listOf(SpotifyLikedTrackEntity(track.id, null, pending = true, addedAt = now())))
                    onSpotifyChanged(listOf(track), emptySet())
                } else {
                    remote.removeFromLibrary(listOf(uri))
                    val gone = dao.likedTrack(track.id)
                    if (gone != null && canPull()) unlikeRemoved(listOf(gone)) else dao.deleteLikedTracks(listOf(track.id))
                    onSpotifyChanged(emptyList(), setOf(track.id))
                }
                publish()
                SpotifyNotices.show(if (liked) SpotifyNotice.LIKED else SpotifyNotice.UNLIKED)
                if (canPull()) pull()
            } catch (error: SpotifyError) {
                logger("Like not changed on Spotify: ${error.message}")
                SpotifyNotices.show(SpotifyNotice.FAILED)
            }
        }
    }

    private suspend fun publish() {
        val pending = dao.outboxCount(notFound = false)
        val notFound = dao.outboxCount(notFound = true)
        mutableStatus.update { it.copy(pending = pending, notFound = notFound, syncedAt = settings().meldSpotifyLikesSyncedAt) }
        publishLiked()
    }

    private suspend fun flushWithRetries() {
        var failures = 0
        var retry: Job? = null
        for (request in flushRequests) {
            retry?.cancel()
            var error: SpotifyError? = null
            guarded {
                error = flush()
                // With nothing to bring in from Spotify, an emptied outbox is all there is to a sync.
                if (error == null && canPush() && !settings().meldSpotifyLikesPull) {
                    settings().meldSpotifyLikesSyncedAt = now()
                    publish()
                }
            }
            val wait =
                when (val stopped = error) {
                    null -> null.also { failures = 0 }

                    // Nothing to wait for: signing in again asks for a flush.
                    is SpotifyError.SessionExpired, is SpotifyError.NotLoggedIn -> null

                    is SpotifyError.RateLimited -> maxOf(stopped.retryAfterSeconds.seconds, backoff(++failures))

                    else -> backoff(++failures)
                }
            if (wait != null) {
                retry =
                    scope.launch {
                        delay(wait)
                        flushRequests.trySend(Unit)
                    }
            }
        }
    }

    /** A background loop must outlive one bad run: an error here would otherwise end it, or the app. */
    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancellation: CancellationException) {
            // Only this sync being cancelled ends it. Upstream ends a request of its own with a cancellation
            // too (when the YouTube session changes, at every start), and taken for the sync's own that ended
            // the loops above for the whole run without a word: the library never finished coming in.
            currentCoroutineContext().ensureActive()
            logger("Like sync failed: a request was dropped under it (${cancellation.message})")
        } catch (error: Exception) {
            logger("Like sync failed: $error")
        }
    }

    private companion object {
        const val TRACK_URI = "spotify:track:"

        // Part of the remembered fingerprint: raising it makes every install read the whole list once more.
        // 2: the like dates are kept.
        const val FINGERPRINT_VERSION = 2
        // Raising it has every install tell the origins again.
        // 3: a library cut up by songs without a date is still one library.
        const val ORIGINS_VERSION = 3
        const val IMPORT_BATCH = 10
        val PULL_INTERVAL = 1.hours
        val PROFILE_RETRY = 5.minutes

        fun backoff(failures: Int): Duration = minOf(30.seconds * (1 shl (failures - 1).coerceAtMost(6)), 30.minutes)
    }
}

/** A row good enough to act on in the user's Spotify library: the user's own choice or a confident match. */
private val SpotifyMatchEntity.isTrusted: Boolean
    get() = youtubeId != null && (isManualOverride || confidence == MatchConfidence.HIGH)

private fun epochMillisOrNull(iso: String): Long? = runCatching { Instant.parse(iso).toEpochMilliseconds() }.getOrNull()
