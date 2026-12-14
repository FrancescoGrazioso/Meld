package com.meld.migration

import androidx.room3.immediateTransaction
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import com.meld.db.SpotifyMatchDao
import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.likes.HeldLikes
import com.meld.spotify.playback.SpotifyResolution
import com.meld.spotify.playback.asOwnRequest
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.Song
import com.metrolist.shared.db.upsertHistorySong
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.state.SongLikeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.koin.mp.KoinPlatform
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * How the pre-KMP Meld named a song it only knew from Spotify: the prefix and the Spotify track id. A song
 * of the Spotify search that was liked, put in a playlist or downloaded from its menu was stored under that
 * name, and came over with the library. YouTube has no such song: it cannot be played.
 */
internal const val LEGACY_SPOTIFY_SONG_PREFIX = "spotify:"

/** The matcher version given to what the old app had matched, so no current match is ever taken for one. */
internal const val LEGACY_MATCHER_VERSION = 0

private val SPOTIFY_TRACK_ID = Regex("[A-Za-z0-9]{22}")

private const val RETRIES = 3

// The rows whose id starts with the prefix, by the range of the key and not by a pattern, which reads every row.
private const val LEGACY_ID_RANGE = "id >= 'spotify:' AND id < 'spotify;'"

/** What a run of [LegacySpotifySongs.repair] found and did. Counts only, so it can be logged. */
data class LegacySpotifyRepair(
    val found: Int = 0,
    val converted: Int = 0,
    /** Of [converted], those that may be another version of the song. */
    val lowConfidence: Int = 0,
    /** Of [converted], those YouTube had no match for and that became what the old app used to play. */
    val fromOldMatches: Int = 0,
    /** No YouTube song for them: left as they are. */
    val unmatched: Int = 0,
    /** YouTube could not be asked: tried again at the next start. */
    val failed: Int = 0,
)

/** The liked songs as upstream keeps them, for the one caller that swaps a song of the list for another. */
interface LegacySongLikes {
    fun liked(): List<SongItem>

    /** Puts [songs] in place of the list. Nothing is told to YouTube or to Spotify. */
    fun replace(songs: List<SongItem>)

    /** Keeps the like of [songId] off YouTube, as made at [at]: YouTube's list would otherwise drop it. */
    fun hold(
        songId: String,
        at: Long,
    )
}

internal object SongLikeStateLegacyLikes : LegacySongLikes {
    override fun liked(): List<SongItem> = SongLikeState.likedSongsFlow.value

    override fun replace(songs: List<SongItem>) {
        SongLikeState.replaceLikesLocally(songs)
    }

    override fun hold(
        songId: String,
        at: Long,
    ) = HeldLikes.hold(songId, at)
}

/**
 * Turns the songs the old app left under a Spotify name (see [LEGACY_SPOTIFY_SONG_PREFIX]) into the YouTube
 * songs they stand for. Each is matched as a Spotify track is when it is played: [resolve] is the app's
 * resolver, which needs no Spotify session here because the row already has the title, the artists and the
 * duration. A match of low confidence is taken too, as it is for playback. When YouTube has nothing, what
 * the old app itself played for the track is used, if the import kept it ([LEGACY_MATCHER_VERSION]).
 *
 * The YouTube song takes the place of the old one where the user put it: in the liked songs at the same
 * position, in every playlist at the same position, in the listening history, and in the library. The old
 * row then goes, with its artists and albums of the same kind when nothing else uses them. A song with no
 * match at all is left alone and tried again when the resolver would search again.
 *
 * Safe to run at every start: with nothing to do it is one read of the key of a table.
 */
class LegacySpotifySongs(
    private val resolve: suspend (SpotifyTrack) -> SpotifyResolution,
    private val matches: SpotifyMatchDao,
    private val songsById: suspend (List<String>) -> List<SongItem>,
    private val likes: LegacySongLikes,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val log: (String) -> Unit = {},
    // A song YouTube could not be asked about is asked about again after this long, a few times.
    private val retryAfter: Duration = 20.seconds,
) {
    private val running = Mutex()

    /** Starts [repair] on its own scope and returns at once. A problem there is logged, never thrown. */
    fun start(database: MusicDatabase) {
        scope.launch {
            try {
                repair(database)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("The songs the old app left under a Spotify name could not be put right: ${e::class.simpleName}")
            }
        }
    }

    suspend fun repair(database: MusicDatabase): LegacySpotifyRepair =
        running.withLock {
            var total = pass(database)
            // YouTube is often not ready to answer in the first seconds of the app: what failed is tried again.
            repeat(RETRIES) {
                if (total.failed == 0) return@withLock total
                delay(retryAfter)
                val again = pass(database)
                total =
                    again.copy(
                        found = total.found,
                        converted = total.converted + again.converted,
                        lowConfidence = total.lowConfidence + again.lowConfidence,
                        fromOldMatches = total.fromOldMatches + again.fromOldMatches,
                    )
            }
            total
        }

    private suspend fun pass(database: MusicDatabase): LegacySpotifyRepair =
        run {
            val stored = database.dao().getSongsByIds(database.legacySongIds()).associateBy { it.id }
            // A like can be all that is left of such a song.
            val likedOnly = likes.liked().filter { it.id.startsWith(LEGACY_SPOTIFY_SONG_PREFIX) && it.id !in stored }
            val tracks = stored.values.mapNotNull { it.asSpotifyTrack() } + likedOnly.mapNotNull { it.asSpotifyTrack() }
            log("Looking for songs the old app left under a Spotify name: ${stored.size} in the library, ${likedOnly.size} only liked, ${tracks.size} to look up")
            if (tracks.isEmpty()) return@run LegacySpotifyRepair()

            var result = LegacySpotifyRepair(found = tracks.size)
            for (track in tracks) {
                val oldId = LEGACY_SPOTIFY_SONG_PREFIX + track.id
                // Read before the search, which writes its own answer over the row.
                val oldMatch = matches.get(track.id)?.takeIf { !it.isManualOverride && it.matcherVersion == LEGACY_MATCHER_VERSION }
                val resolution =
                    try {
                        asOwnRequest { resolve(track) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        SpotifyResolution.Failed(e)
                    }
                log("Song ${result.converted + result.unmatched + result.failed + 1} of ${tracks.size}: ${resolution::class.simpleName}${if (oldMatch != null) ", the old app had a match" else ""}")
                when (resolution) {
                    is SpotifyResolution.Matched -> {
                        replace(database, oldId, stored[oldId], resolution.song)
                        result = result.copy(converted = result.converted + 1, lowConfidence = result.lowConfidence + if (resolution.lowConfidence) 1 else 0)
                    }

                    is SpotifyResolution.NoMatch -> {
                        val played =
                            oldMatch?.youtubeId?.let { id ->
                                try {
                                    asOwnRequest { songsById(listOf(id)) }.firstOrNull { it.id == id && !it.isUnavailable }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                            }
                        if (played == null) {
                            // The search wrote "no match" over what the old app played: put back, for the next start.
                            if (oldMatch != null) {
                                matches.deleteAutomatic(track.id)
                                matches.insertIfAbsent(oldMatch)
                            }
                            result = result.copy(unmatched = result.unmatched + 1)
                        } else {
                            replace(database, oldId, stored[oldId], played)
                            result = result.copy(converted = result.converted + 1, fromOldMatches = result.fromOldMatches + 1)
                        }
                    }

                    is SpotifyResolution.Failed -> {
                        result = result.copy(failed = result.failed + 1)
                    }
                }
            }
            if (result.converted > 0) database.dropUnusedLegacyArtistsAndAlbums()
            log(
                "Songs the old app left under a Spotify name: ${result.found} found, ${result.converted} turned into YouTube songs " +
                    "(${result.lowConfidence} of low confidence, ${result.fromOldMatches} from the old app's matches), " +
                    "${result.unmatched} without a match, ${result.failed} not looked up",
            )
            result
        }

    private suspend fun replace(
        database: MusicDatabase,
        oldId: String,
        old: Song?,
        song: SongItem,
    ) {
        if (old != null) {
            database.useWriterConnection { connection ->
                connection.immediateTransaction {
                    val dao = database.dao()
                    dao.upsertHistorySong(song)
                    val made = checkNotNull(dao.getSongById(song.id)) { "The YouTube song was not stored" }.song
                    dao.update(
                        made.copy(
                            inLibrary = made.inLibrary ?: old.song.inLibrary,
                            liked = made.liked || old.song.liked,
                            likedDate = made.likedDate ?: old.song.likedDate,
                            totalPlayTime = made.totalPlayTime + old.song.totalPlayTime,
                        ),
                    )
                    // Where the user put the song: the same place in each playlist, the same plays in the history.
                    for (table in listOf("playlist_song_map", "event")) {
                        usePrepared("UPDATE `$table` SET songId = ? WHERE songId = ?") {
                            it.bindText(1, song.id)
                            it.bindText(2, oldId)
                            it.step()
                        }
                    }
                    // Its artists, album, lyrics and the rest are of a song that never existed: they go with it.
                    dao.delete(old.song)
                }
            }
        }
        val liked = likes.liked()
        if (liked.none { it.id == oldId }) return
        val alreadyLiked = liked.any { it.id == song.id }
        likes.replace(liked.mapNotNull { if (it.id != oldId) it else song.takeUnless { alreadyLiked } })
        // The database keeps its dates as UTC wall time, as upstream's Converters reads them.
        if (!alreadyLiked) likes.hold(song.id, old?.song?.likedDate?.toInstant(TimeZone.UTC)?.toEpochMilliseconds() ?: now())
    }

    private suspend fun MusicDatabase.legacySongIds(): List<String> =
        useReaderConnection { connection ->
            connection.usePrepared("SELECT id FROM song WHERE $LEGACY_ID_RANGE") { statement ->
                buildList { while (statement.step()) add(statement.getText(0)) }
            }
        }

    // Only what no song uses and the user did not save: the old app made them for the songs that are now gone.
    private suspend fun MusicDatabase.dropUnusedLegacyArtistsAndAlbums() {
        useWriterConnection { connection ->
            connection.immediateTransaction {
                for (
                    sql in listOf(
                        "DELETE FROM artist WHERE $LEGACY_ID_RANGE AND bookmarkedAt IS NULL " +
                            "AND id NOT IN (SELECT artistId FROM song_artist_map) AND id NOT IN (SELECT artistId FROM album_artist_map)",
                        "DELETE FROM album WHERE $LEGACY_ID_RANGE AND bookmarkedAt IS NULL AND id NOT IN (SELECT albumId FROM song_album_map)",
                    )
                ) {
                    usePrepared(sql) { it.step() }
                }
            }
        }
    }

    private fun Song.asSpotifyTrack(): SpotifyTrack? =
        spotifyTrack(
            id = id,
            title = song.title,
            artists = orderedArtists.map { it.name },
            album = song.albumName ?: album?.title,
            durationSeconds = song.duration.toLong(),
            explicit = song.explicit,
        )

    private fun SongItem.asSpotifyTrack(): SpotifyTrack? =
        spotifyTrack(id, title, artists.map { it.name }, album?.name, duration ?: 0, isExplicit)

    // Null for a name that is not a Spotify track's: nothing here knows what it stands for.
    private fun spotifyTrack(
        id: String,
        title: String,
        artists: List<String>,
        album: String?,
        durationSeconds: Long,
        explicit: Boolean,
    ): SpotifyTrack? {
        val trackId = id.removePrefix(LEGACY_SPOTIFY_SONG_PREFIX)
        if (!SPOTIFY_TRACK_ID.matches(trackId) || title.isBlank()) return null
        return SpotifyTrack(
            id = trackId,
            uri = "spotify:track:$trackId",
            name = title,
            artists = artists.filter(String::isNotBlank).map { SpotifyArtist(id = "", uri = "", name = it) },
            album = album?.takeIf(String::isNotBlank)?.let { SpotifyAlbum(id = "", uri = "", name = it) },
            durationMs = durationSeconds.coerceAtLeast(0) * 1000,
            explicit = explicit,
        )
    }
}

/**
 * Called by each platform once the library is open and upstream has brought its likes in: puts right the
 * songs the old app left under a Spotify name, see [LegacySpotifySongs]. Returns at once.
 */
fun repairLegacySpotifySongs(database: MusicDatabase) {
    KoinPlatform.getKoinOrNull()?.getOrNull<LegacySpotifySongs>()?.start(database)
}
