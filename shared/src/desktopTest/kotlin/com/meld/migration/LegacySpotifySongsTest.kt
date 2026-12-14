package com.meld.migration

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.meld.db.MeldDatabase
import com.meld.db.SpotifyMatchEntity
import com.meld.db.getMeldDatabaseBuilder
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.match.MatchConfidence
import com.meld.spotify.match.TrackMatcher
import com.meld.spotify.playback.SpotifyResolution
import com.metrolist.shared.db.JdbcSQLiteDriver
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Duration

private const val TRACK = "3eYaxbCWJ9gj4OqGVekwgm"
private const val OLD = "spotify:$TRACK"
private const val YOUTUBE = "yyyyyyyyyyy"
private const val LIKED_AT = 1_700_000_000_000L
private const val NOW = 1_800_000_000_000L

/**
 * Over a library database as Room makes it today, filled the way the old app's songs arrive in it: the song
 * under its Spotify name, with an artist and an album of the same kind, liked, in a playlist and played.
 * A change of upstream's schema that the repair does not follow fails here.
 */
class LegacySpotifySongsTest {
    private class Likes(
        var list: List<SongItem>,
    ) : LegacySongLikes {
        val held = linkedMapOf<String, Long>()

        override fun liked() = list

        override fun replace(songs: List<SongItem>) {
            list = songs
        }

        override fun hold(
            songId: String,
            at: Long,
        ) {
            held[songId] = at
        }
    }

    private class Library(
        val file: File,
        val music: MusicDatabase,
        val meld: MeldDatabase,
        val likes: Likes,
    ) {
        val asked = mutableListOf<SpotifyTrack>()
        var answer: (SpotifyTrack) -> SpotifyResolution = { SpotifyResolution.Matched(song(YOUTUBE, "Song"), lowConfidence = false) }
        var onYouTube: List<SongItem> = emptyList()

        val repair =
            LegacySpotifySongs(
                resolve = { track -> answer(track.also(asked::add)) },
                matches = meld.spotifyMatchDao(),
                songsById = { ids -> onYouTube.filter { it.id in ids } },
                likes = likes,
                scope = CoroutineScope(Dispatchers.Default),
                now = { NOW },
                retryAfter = Duration.ZERO,
            )

        fun songIds(): List<String> = file.read("SELECT id FROM song ORDER BY id")

        fun playlist(): List<String> = file.read("SELECT songId FROM playlist_song_map WHERE playlistId = 'p1' ORDER BY position")

        // Room keeps the file open in WAL mode, where another connection reads what was committed.
        private fun File.read(query: String): List<String> =
            sql { connection -> connection.prepare(query).use { statement -> buildList { while (statement.step()) add(statement.getText(0)) } } }
    }

    /** The library with [rows] put in before Room opens it, and [liked] as upstream's liked songs. */
    private fun withLibrary(
        liked: List<SongItem> = listOf(song("aaaaaaaaaaa", "First"), song(OLD, "Song"), song("bbbbbbbbbbb", "Last")),
        rows: (SQLiteConnection) -> Unit = ::oldAppSong,
        block: suspend Library.() -> Unit,
    ) = runBlocking {
        val directory = Files.createTempDirectory("legacy-spotify-songs").toFile()
        val file = directory.resolve("song.db")
        // Room makes the schema; the rows go in the way the conversion of an old library leaves them.
        getDatabaseBuilder(file).build().run {
            dao().eventCount().first()
            close()
        }
        file.sql(rows)
        val music = getDatabaseBuilder(file).build()
        val meld = getMeldDatabaseBuilder(directory.resolve("meld.db")).build()
        try {
            Library(file, music, meld, Likes(liked)).block()
        } finally {
            music.close()
            meld.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun aSongLeftUnderASpotifyNameBecomesTheYouTubeSongWhereTheUserPutIt() =
        withLibrary {
            val result = repair.repair(music)

            assertEquals(LegacySpotifyRepair(found = 1, converted = 1), result)
            // It was looked up as the Spotify track it is, from what the row itself says.
            with(asked.single()) {
                assertEquals(TRACK, id)
                assertEquals("Song", name)
                assertEquals(listOf("Singer"), artists.map { it.name })
                assertEquals("Record", album?.name)
                assertEquals(204_000, durationMs)
            }
            assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb", YOUTUBE), songIds())
            assertEquals(listOf("aaaaaaaaaaa", YOUTUBE, "bbbbbbbbbbb"), playlist())
            val made = checkNotNull(music.dao().getSongById(YOUTUBE)).song
            assertEquals(true, made.liked)
            assertEquals(LIKED_AT, made.likedDate?.let(com.metrolist.shared.db.Converters()::dateToTimestamp))
            assertEquals(true, made.inLibrary != null)
            assertEquals(5_000, made.totalPlayTime)
            assertEquals(1, music.dao().eventCount().first())
            assertEquals(listOf(YOUTUBE), file.sql { it.texts("SELECT songId FROM event") })
            // The artist and the album the old app made for it are gone; the ones the user saved are not.
            assertEquals(listOf("spotify:savedArtist"), file.sql { it.texts("SELECT id FROM artist WHERE id LIKE 'spotify:%'") })
            assertEquals(emptyList(), file.sql { it.texts("SELECT id FROM album WHERE id LIKE 'spotify:%'") })

            // The like keeps its place in the list and its date, and nothing was sent anywhere for it.
            assertEquals(listOf("aaaaaaaaaaa", YOUTUBE, "bbbbbbbbbbb"), likes.list.map { it.id })
            assertEquals(mapOf(YOUTUBE to LIKED_AT), likes.held)

            // Nothing is left to do: the next start asks YouTube nothing.
            asked.clear()
            assertEquals(LegacySpotifyRepair(), repair.repair(music))
            assertEquals(emptyList(), asked)
        }

    @Test
    fun aSongTheLibraryAlreadyHasIsNotDoubled() =
        withLibrary(
            liked = listOf(song(YOUTUBE, "Song"), song(OLD, "Song")),
            rows = { db ->
                oldAppSong(db)
                db.insert("song", "id" to YOUTUBE, "title" to "Song", "duration" to 204, "liked" to 1, "likedDate" to 42, "totalPlayTime" to 1_000)
                db.insert("playlist_song_map", "playlistId" to "p1", "songId" to YOUTUBE, "position" to 3)
            },
        ) {
            assertEquals(1, repair.repair(music).converted)

            assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb", YOUTUBE), songIds())
            // A playlist may hold a song twice: both places stay.
            assertEquals(listOf("aaaaaaaaaaa", YOUTUBE, "bbbbbbbbbbb", YOUTUBE), playlist())
            val kept = checkNotNull(music.dao().getSongById(YOUTUBE)).song
            assertEquals(42, kept.likedDate?.let(com.metrolist.shared.db.Converters()::dateToTimestamp))
            assertEquals(6_000, kept.totalPlayTime)
            assertEquals(listOf(YOUTUBE), likes.list.map { it.id })
            assertEquals(emptyMap(), likes.held)
        }

    @Test
    fun aMatchOfLowConfidenceIsTakenAsItIsForPlayback() =
        withLibrary {
            answer = { SpotifyResolution.Matched(song(YOUTUBE, "Song (Live)"), lowConfidence = true) }
            assertEquals(LegacySpotifyRepair(found = 1, converted = 1, lowConfidence = 1), repair.repair(music))
            assertEquals(listOf("aaaaaaaaaaa", YOUTUBE, "bbbbbbbbbbb"), playlist())
        }

    @Test
    fun withoutAMatchTheOldAppsOwnChoiceIsUsedAndOtherwiseTheSongIsLeftAlone() =
        withLibrary {
            answer = { SpotifyResolution.NoMatch }
            assertEquals(LegacySpotifyRepair(found = 1, unmatched = 1), repair.repair(music))
            assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb", OLD), songIds())
            assertEquals(listOf("aaaaaaaaaaa", OLD, "bbbbbbbbbbb"), likes.list.map { it.id })

            // What the import kept of the old app's matches, for this song.
            meld.spotifyMatchDao().insertIfAbsent(oldMatch(TRACK, YOUTUBE))
            // The video is gone from YouTube: still nothing to turn the song into.
            assertEquals(1, repair.repair(music).unmatched)

            onYouTube = listOf(song(YOUTUBE, "Song"))
            assertEquals(LegacySpotifyRepair(found = 1, converted = 1, fromOldMatches = 1), repair.repair(music))
            assertEquals(listOf("aaaaaaaaaaa", YOUTUBE, "bbbbbbbbbbb"), playlist())
            assertEquals(listOf("aaaaaaaaaaa", YOUTUBE, "bbbbbbbbbbb"), likes.list.map { it.id })
        }

    @Test
    fun aSongYouTubeCouldNotBeAskedAboutIsTriedAgain() =
        withLibrary {
            answer = { SpotifyResolution.Failed(RuntimeException("no route to host")) }
            assertEquals(LegacySpotifyRepair(found = 1, failed = 1), repair.repair(music))
            assertEquals(listOf("aaaaaaaaaaa", OLD, "bbbbbbbbbbb"), playlist())

            answer = { SpotifyResolution.Matched(song(YOUTUBE, "Song"), lowConfidence = false) }
            assertEquals(1, repair.repair(music).converted)
        }

    @Test
    fun aRequestYouTubesClientDropsDoesNotEndTheRepairInSilence() =
        withLibrary {
            // What upstream does when the YouTube session changes under a request, as it does when the app starts:
            // it throws a cancellation, though nobody cancelled the repair. On the device the repair stopped there.
            var dropped = 0
            answer = {
                if (dropped++ < 2) throw kotlinx.coroutines.CancellationException("YouTube session changed")
                SpotifyResolution.Matched(song(YOUTUBE, "Song"), lowConfidence = false)
            }
            assertEquals(LegacySpotifyRepair(found = 1, converted = 1), repair.repair(music))
            assertEquals(3, asked.size)
            assertEquals(listOf("aaaaaaaaaaa", YOUTUBE, "bbbbbbbbbbb"), playlist())
        }

    @Test
    fun aLikeThatIsAllThatIsLeftOfSuchASongIsTurnedToo() =
        withLibrary(rows = {}) {
            assertEquals(LegacySpotifyRepair(found = 1, converted = 1), repair.repair(music))
            assertEquals(listOf("aaaaaaaaaaa", YOUTUBE, "bbbbbbbbbbb"), likes.list.map { it.id })
            // It has no date of its own: it is held as made now.
            assertEquals(mapOf(YOUTUBE to NOW), likes.held)
            assertNull(music.dao().getSongById(YOUTUBE))
        }

    @Test
    fun aNameThatIsNotASpotifyTracksIsNotTouched() =
        withLibrary(
            liked = listOf(song("spotify:not-a-track", "Odd")),
            rows = { db -> db.insert("song", "id" to "spotify:playlistOrSomethingElse", "title" to "Odd", "duration" to 1) },
        ) {
            assertEquals(LegacySpotifyRepair(), repair.repair(music))
            assertEquals(emptyList(), asked)
            assertEquals(listOf("spotify:playlistOrSomethingElse"), songIds())
        }

    @Test
    fun theOldAppsMatchesAreNeverTakenForCurrentOnes() {
        assertNotEquals(TrackMatcher.VERSION, LEGACY_MATCHER_VERSION)
    }
}

private fun song(
    id: String,
    title: String,
) = SongItem(id = id, title = title, thumbnail = null, artists = listOf(ArtistTiny(null, "Singer")), album = null, duration = 204)

private fun oldMatch(
    spotifyId: String,
    youtubeId: String,
) = SpotifyMatchEntity(
    spotifyId = spotifyId,
    youtubeId = youtubeId,
    score = 0.5,
    confidence = MatchConfidence.LOW,
    isManualOverride = false,
    matcherVersion = LEGACY_MATCHER_VERSION,
    createdAt = 1,
    updatedAt = 1,
    title = "Song",
    artists = listOf("Singer"),
    album = null,
    durationMs = null,
    explicit = null,
    isrc = null,
)

/** One song as the old app stored it from the Spotify search, between two ordinary songs of a playlist. */
private fun oldAppSong(db: SQLiteConnection) {
    db.insert("song", "id" to "aaaaaaaaaaa", "title" to "First", "duration" to 100)
    db.insert("song", "id" to "bbbbbbbbbbb", "title" to "Last", "duration" to 100)
    db.insert(
        "song",
        "id" to OLD,
        "title" to "Song",
        "duration" to 204,
        "albumId" to "spotify:album1",
        "albumName" to "Record",
        "liked" to 1,
        "likedDate" to LIKED_AT,
        "inLibrary" to LIKED_AT,
        "totalPlayTime" to 5_000,
    )
    db.insert("artist", "id" to "spotify:artist1", "name" to "Singer")
    db.insert("artist", "id" to "spotify:savedArtist", "name" to "Followed", "bookmarkedAt" to 7)
    db.insert("song_artist_map", "songId" to OLD, "artistId" to "spotify:artist1", "position" to 0)
    db.insert("album", "id" to "spotify:album1", "title" to "Record")
    db.insert("song_album_map", "songId" to OLD, "albumId" to "spotify:album1", "index" to 0)
    db.insert("playlist", "id" to "p1", "name" to "Mine")
    db.insert("playlist_song_map", "playlistId" to "p1", "songId" to "aaaaaaaaaaa", "position" to 0)
    db.insert("playlist_song_map", "playlistId" to "p1", "songId" to OLD, "position" to 1)
    db.insert("playlist_song_map", "playlistId" to "p1", "songId" to "bbbbbbbbbbb", "position" to 2)
    db.insert("event", "songId" to OLD, "timestamp" to 5, "playTime" to 5_000)
}

private inline fun <T> File.sql(block: (SQLiteConnection) -> T): T = JdbcSQLiteDriver().open(path).use(block)

private fun SQLiteConnection.texts(sql: String): List<String> = prepare(sql).use { statement -> buildList { while (statement.step()) add(statement.getText(0)) } }

/** Inserts [values] and a filler for every other column that needs one. */
private fun SQLiteConnection.insert(
    table: String,
    vararg values: Pair<String, Any?>,
) {
    val given = values.toMap()
    val required =
        prepare("PRAGMA table_info(`$table`)").use {
            buildList { while (it.step()) if (it.getLong(3) != 0L && it.isNull(4) && it.getLong(5) == 0L) add(it.getText(1)) }
        }
    val row = (given.keys + required).associateWith { given[it] ?: 0 }
    val literals = row.values.map { if (it is String) "'$it'" else it.toString() }
    execSQL("INSERT INTO `$table` (${row.keys.joinToString { "`$it`" }}) VALUES (${literals.joinToString()})")
}
