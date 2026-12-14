package com.meld.spotify.playback

import com.meld.db.SpotifyMatchDao
import com.meld.db.SpotifyMatchEntity
import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.match.MatchConfidence
import com.meld.spotify.match.MatchQuery
import com.meld.spotify.match.ScoredCandidate
import com.meld.spotify.match.SearchStep
import com.meld.spotify.match.TrackMatcher
import com.meld.spotify.match.buildSearchPlan
import com.meld.spotify.match.toMatchCandidate
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.youtube.logging.YtLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

sealed interface SpotifyResolution {
    data class Matched(
        val song: SongItem,
        val lowConfidence: Boolean,
    ) : SpotifyResolution

    data object NoMatch : SpotifyResolution

    /** YouTube could not be asked. Nothing was stored, so the next attempt asks again. */
    data class Failed(
        val cause: Throwable,
    ) : SpotifyResolution
}

/**
 * Finds the YouTube song for a Spotify track: stored match first, then YouTube search scored by
 * [TrackMatcher]. One instance must serve every caller, because it holds the only limit on
 * concurrent YouTube searches.
 *
 * [search] must throw when YouTube cannot be reached, and must not record search history.
 * [songsById] returns the songs it could load and leaves out the others.
 * [scope] runs the searches, so a search shared by two callers survives one of them cancelling.
 */
class SpotifyTrackResolver(
    private val dao: SpotifyMatchDao,
    private val search: suspend (SearchStep) -> List<SongItem>,
    private val songsById: suspend (List<String>) -> List<SongItem>,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    // Whether YouTube Music resolves an ISRC typed as search text is unmeasured.
    private val includeIsrc: Boolean = false,
    maxConcurrentSearches: Int = 3,
    // Told after the user made or dropped a choice of their own.
    private val onManualChange: suspend () -> Unit = {},
) {
    private class Flight(
        val work: Deferred<SpotifyResolution>,
        var waiters: Int = 0,
    )

    private val searches = Semaphore(maxConcurrentSearches)
    private val flights = mutableMapOf<String, Flight>()
    private val flightsLock = Mutex()

    suspend fun resolve(track: SpotifyTrack): SpotifyResolution = resolveAll(listOf(track)).single()

    /** Results are in the order of [tracks]. Stored matches cost one query and one YouTube request in total. */
    suspend fun resolveAll(tracks: List<SpotifyTrack>): List<SpotifyResolution> =
        coroutineScope {
            val rows =
                dao
                    .getAll(tracks.map { it.id })
                    .filter { it.isManualOverride || it.matcherVersion == TrackMatcher.VERSION }
                    .associateBy { it.spotifyId }
            val songs = loadSongs(rows.values.mapNotNull { it.youtubeId })
            tracks
                .map { track ->
                    val stored = rows[track.id]?.let { fromStored(it, songs) }
                    async { stored ?: searchShared(track) }
                }.awaitAll()
        }

    /** Null when the row cannot answer and YouTube has to be searched. */
    private fun fromStored(
        row: SpotifyMatchEntity,
        songs: Map<String, SongItem>,
    ): SpotifyResolution? {
        val song = row.youtubeId?.let(songs::get)
        return when {
            song != null -> SpotifyResolution.Matched(song, row.confidence == MatchConfidence.LOW)

            row.youtubeId == null && (row.isManualOverride || now() - row.updatedAt < NO_MATCH_TTL_MS) -> SpotifyResolution.NoMatch

            // The user's choice is never replaced by a search, even while its video cannot be loaded.
            row.isManualOverride -> SpotifyResolution.Failed(IllegalStateException("Override video unavailable"))

            else -> null
        }
    }

    private suspend fun loadSongs(ids: List<String>): Map<String, SongItem> {
        if (ids.isEmpty()) return emptyMap()

        suspend fun load() = asOwnRequest { songsById(ids.distinct()) }.filterNot { it.isUnavailable }.associateBy { it.id }
        return try {
            load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: YouTubeRequestDropped) {
            // Once more: a stored match that cannot be read would be searched for again.
            delay(RETRY_DELAY)
            try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /**
     * [song] with the duration, artists and album YouTube has for it. Some places hand over a bare song (a
     * Speed dial tile keeps no duration), and a match is only trusted when the durations agree.
     */
    suspend fun complete(song: SongItem): SongItem {
        if (song.duration != null && song.artists.isNotEmpty()) return song
        val known = loadSongs(listOf(song.id))[song.id] ?: return song
        return song.copy(
            duration = song.duration ?: known.duration,
            artists = song.artists.ifEmpty { known.artists },
            album = song.album ?: known.album,
        )
    }

    /**
     * What YouTube Music has for [track], for the user to choose from: every step of the search plan, songs
     * before videos, each song once. Throws when YouTube cannot be asked.
     */
    suspend fun candidates(track: SpotifyTrack): List<SongItem> {
        val found = LinkedHashMap<String, SongItem>()
        for (step in buildSearchPlan(track.toMatchQuery(), includeIsrc)) {
            searchWithRetry(step).filterNot { it.isUnavailable }.forEach { found.getOrPut(it.id) { it } }
        }
        return found.values.take(MAX_CANDIDATES)
    }

    /** Makes [song] the one that plays for [track] until the user says otherwise; matching never replaces it. */
    suspend fun choose(
        track: SpotifyTrack,
        song: SongItem,
    ) {
        val query = track.toMatchQuery()
        val time = now()
        dao.saveManualOverride(
            SpotifyMatchEntity(
                spotifyId = track.id,
                youtubeId = song.id,
                score = 1.0,
                confidence = MatchConfidence.HIGH,
                isManualOverride = true,
                matcherVersion = TrackMatcher.VERSION,
                createdAt = time,
                updatedAt = time,
                title = query.title,
                artists = query.artists,
                album = query.album,
                durationMs = query.durationMs,
                explicit = query.explicit,
                isrc = query.isrc,
            ),
        )
        onManualChange()
    }

    /** What is known of every track looked up so far: the id of its YouTube song, or null when it has none. */
    fun links(): Flow<Map<String, String?>> = dao.links(TrackMatcher.VERSION).map { rows -> rows.associate { it.spotifyId to it.youtubeId } }

    /** The YouTube song with this video id, for a link the user gave; null when YouTube has none or cannot be asked. */
    suspend fun songById(videoId: String): SongItem? = loadSongs(listOf(videoId))[videoId]

    /** Drops the user's choice for [track]; the next lookup searches again. */
    suspend fun forgetChoice(track: SpotifyTrack) {
        dao.delete(track.id)
        onManualChange()
    }

    suspend fun isManual(track: SpotifyTrack): Boolean = dao.get(track.id)?.isManualOverride == true

    /**
     * The Spotify track the song [youtubeId] plays for, as it was matched or chosen, the most trustworthy first when
     * there are several. It is what the host's own song menu has of a song that came from Spotify. Null for a song
     * that plays for no track.
     */
    suspend fun trackPlayedBy(youtubeId: String): SpotifyTrack? = dao.getByYoutubeId(youtubeId).firstOrNull()?.toTrack()

    /** Callers asking for the same track share one search; it is cancelled when the last of them leaves. */
    private suspend fun searchShared(track: SpotifyTrack): SpotifyResolution {
        val flight =
            flightsLock.withLock {
                flights.getOrPut(track.id) { Flight(scope.async { searchAndStore(track) }) }.also { it.waiters++ }
            }
        try {
            return flight.work.await()
        } finally {
            withContext(NonCancellable) {
                flightsLock.withLock {
                    if (--flight.waiters == 0) {
                        flight.work.cancel()
                        flights.remove(track.id)
                    }
                }
            }
        }
    }

    private suspend fun searchAndStore(track: SpotifyTrack): SpotifyResolution {
        val query = track.toMatchQuery()
        val best =
            try {
                findBest(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // What failed, never which track: a search that cannot be made is otherwise told by silence alone.
                YtLogger.w(TAG, "A track could not be looked up on YouTube Music: ${e::class.simpleName}: ${e.message}")
                return SpotifyResolution.Failed(e)
            }
        val time = now()
        dao.saveAutomatic(
            SpotifyMatchEntity(
                spotifyId = track.id,
                youtubeId = best?.first?.id,
                score = best?.second?.score?.total ?: 0.0,
                confidence = best?.second?.score?.confidence ?: MatchConfidence.NONE,
                isManualOverride = false,
                matcherVersion = TrackMatcher.VERSION,
                createdAt = time,
                updatedAt = time,
                title = query.title,
                artists = query.artists,
                album = query.album,
                durationMs = query.durationMs,
                explicit = query.explicit,
                isrc = query.isrc,
            ),
        )
        return best?.let { (song, scored) -> SpotifyResolution.Matched(song, scored.score.confidence == MatchConfidence.LOW) }
            ?: SpotifyResolution.NoMatch
    }

    private suspend fun findBest(query: MatchQuery): Pair<SongItem, ScoredCandidate>? {
        for (step in buildSearchPlan(query, includeIsrc)) {
            val songs = searchWithRetry(step).filterNot { it.isUnavailable }
            val best = TrackMatcher.best(query, songs.map { it.toMatchCandidate() }) ?: continue
            return songs.first { it.id == best.candidate.id } to best
        }
        return null
    }

    private suspend fun searchWithRetry(step: SearchStep): List<SongItem> =
        try {
            searches.withPermit { asOwnRequest { search(step) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            delay(RETRY_DELAY)
            searches.withPermit { asOwnRequest { search(step) } }
        }

    private companion object {
        const val TAG = "MeldSpotifyMatch"

        // A song missing from YouTube today may be uploaded later.
        val NO_MATCH_TTL_MS = 7.days.inWholeMilliseconds
        val RETRY_DELAY = 1.seconds
        const val MAX_CANDIDATES = 30
    }
}

/** A request YouTube's client ended by itself, see [asOwnRequest]. */
internal class YouTubeRequestDropped(
    cause: CancellationException,
) : Exception("YouTube dropped the request: ${cause.message}", cause)

/**
 * [block], a request to YouTube, with its failures told apart from this caller being cancelled. Upstream ends
 * a request of its own with a cancellation when the YouTube session changes under it, which happens at every
 * start of the app; left as it is, that cancellation ends whoever was asking, without a word. Only a
 * cancellation of the caller itself goes on as one: the other is a request that failed.
 */
internal suspend fun <T> asOwnRequest(block: suspend () -> T): T =
    try {
        block()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        throw YouTubeRequestDropped(e)
    }

/** The track as the match table remembers it: enough to list it and to search for it again; the artwork is not kept. */
internal fun SpotifyMatchEntity.toTrack() =
    SpotifyTrack(
        id = spotifyId,
        uri = "spotify:track:$spotifyId",
        name = title,
        artists = artists.map { SpotifyArtist("", "", it) },
        album = album?.let { SpotifyAlbum("", "", it) },
        durationMs = durationMs ?: 0,
        explicit = explicit == true,
        isrc = isrc,
    )

internal fun SpotifyTrack.toMatchQuery(): MatchQuery =
    MatchQuery(
        title = name,
        artists = artists.map { it.name },
        album = album?.name,
        durationMs = durationMs.takeIf { it > 0 },
        // The parsers turn a missing rating into false, so only "explicit" is something Spotify said.
        explicit = true.takeIf { explicit },
        isrc = isrc,
    )
