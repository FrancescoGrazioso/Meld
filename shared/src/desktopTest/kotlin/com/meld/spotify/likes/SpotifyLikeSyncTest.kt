package com.meld.spotify.likes

import com.meld.db.MeldDatabase
import com.meld.db.SpotifyMatchDao
import com.meld.db.SpotifyMatchEntity
import com.meld.db.buildMeldDatabase
import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyArtistOverview
import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyConnectionState.Connected
import com.meld.spotify.SpotifyConnectionState.Disconnected
import com.meld.spotify.SpotifyConnectionState.Expired
import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyLibraryItem
import com.meld.spotify.SpotifyPage
import com.meld.spotify.SpotifyPlaylistPage
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.SpotifyTrackItem
import com.meld.spotify.library.SpotifyCollectionType
import com.meld.spotify.library.SpotifyLibrary
import com.meld.spotify.library.SpotifyLibraryStore
import com.meld.spotify.match.MatchConfidence
import com.meld.spotify.playback.FakeMatchDao
import com.meld.spotify.playback.FakeYouTube
import com.meld.spotify.playback.SpotifyTrackResolver
import com.meld.spotify.playback.storedMatch
import com.meld.spotify.playback.track
import com.meld.spotify.playback.ytSong
import com.metrolist.shared.api.SongVote
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val USER = "user-1"

private fun uri(number: Int) = "spotify:track:sp$number"

private class FakeConnection : SpotifyConnection {
    override val state = MutableStateFlow<SpotifyConnectionState>(Connected("Tester", null, USER))

    override fun login(spDc: String) = Unit

    override fun logout() = Unit

    override fun refresh() = Unit
}

/** The account's Liked Songs, newest first. "Artist Song N" is found as the track spN unless [found] says otherwise. */
private class FakeSpotify : SpotifyLikesRemote {
    val liked = mutableListOf<SpotifyTrackItem>()
    val added = mutableListOf<String>()
    val removed = mutableListOf<String>()
    var error: SpotifyError? = null
    var failAtOffset: Int? = null
    var reportedTotal: Int? = null
    var pageRequests = 0
    var searches = 0
    var found: (String) -> List<SpotifyTrack> = { listOf(track(it.substringAfterLast(' ').toInt())) }

    // Liked one second apart, in the order given.
    fun like(numbers: Iterable<Int>) =
        numbers.forEach { liked.add(0, SpotifyTrackItem(null, uri(it), Instant.fromEpochSeconds(++clock).toString(), track(it))) }

    private var clock = 0L

    /** Liked in the same second: only the place in the list tells them apart. */
    fun likeAtOnce(vararg numbers: Int) {
        val at = Instant.fromEpochSeconds(++clock).toString()
        numbers.forEach { liked.add(0, SpotifyTrackItem(null, uri(it), at, track(it))) }
    }

    fun like(vararg numbers: Int) = like(numbers.asList())

    /** Liked at a moment of the test's choosing, as the newest like. */
    fun likeAt(
        epochMillis: Long,
        number: Int,
    ) = liked.add(0, SpotifyTrackItem(null, uri(number), Instant.fromEpochMilliseconds(epochMillis).toString(), track(number)))

    fun unlike(numbers: Iterable<Int>) {
        val uris = numbers.mapTo(hashSetOf(), ::uri)
        liked.removeAll { it.uri in uris }
    }

    fun unlike(vararg numbers: Int) = unlike(numbers.asList())

    override suspend fun likedSongs(offset: Int): SpotifyPage<SpotifyTrackItem> {
        error?.let { throw it }
        pageRequests++
        if (offset == failAtOffset) throw SpotifyError.Offline(IOException("connection reset"))
        val end = minOf(offset + 50, liked.size)
        return SpotifyPage(liked.subList(offset, end).toList(), reportedTotal ?: liked.size, end.takeIf { it < liked.size })
    }

    override suspend fun searchTracks(text: String): List<SpotifyTrack> {
        error?.let { throw it }
        searches++
        return found(text)
    }

    override suspend fun addToLibrary(uris: List<String>) {
        error?.let { throw it }
        added += uris
        like(uris.filter { uri -> liked.none { it.uri == uri } }.map { it.removePrefix("spotify:track:sp").toInt() })
    }

    override suspend fun removeFromLibrary(uris: List<String>) {
        error?.let { throw it }
        removed += uris
        liked.removeAll { it.uri in uris }
    }
}

private class FakeLocal : LocalLikes {
    val songs = LinkedHashMap<String, SongItem>()
    val disliked = mutableSetOf<String>()

    fun like(number: Int) {
        songs["yt$number"] = ytSong("yt$number", "Song $number")
    }

    fun unlike(number: Int) {
        songs.remove("yt$number")
    }

    override fun song(id: String) = songs[id]

    override fun isDisliked(id: String) = id in disliked

    /** The songs in the order they were handed over, which is the order upstream sends them to YouTube Music in. */
    val added = mutableListOf<String>()

    /** As upstream sorts by date added: the songs of each call above those of the calls before it. */
    val byDateAdded = mutableListOf<String>()

    override fun add(songs: List<SongItem>) {
        val new = songs.filter { it.id !in this.songs }
        added += new.map { it.id }
        byDateAdded.addAll(0, new.map { it.id })
        new.forEach { this.songs[it.id] = it }
    }

    override fun remove(ids: Collection<String>) = ids.forEach { songs.remove(it) }

    /** What was handed over newest first, then what the user had liked before, newest first as well. */
    override fun order() = byDateAdded.filter { it in songs } + songs.keys.filterNot { it in byDateAdded }.reversed()
}

/** One run of the app over the database in [file]; [stored] is what the settings held when it started. */
private class App(
    file: File,
    scope: CoroutineScope,
    stored: MapSettings = MapSettings(),
    val local: LocalLikes = FakeLocal(),
    inMemoryMatches: Boolean = false,
) {
    var likeDates = emptyMap<String, Long>()
    var likeOrder = SpotifyLikeOrderData()
    val database: MeldDatabase = buildMeldDatabase(file)
    val matches: SpotifyMatchDao = if (inMemoryMatches) FakeMatchDao() else database.spotifyMatchDao()
    val likes = database.spotifyLikeDao()
    val spotify = FakeSpotify()
    val youtube = FakeYouTube()
    val connection = FakeConnection()
    val settings = Settings(stored).also { it.meldSpotifyLikesPull = true }
    val songs get() = (local as FakeLocal).songs
    val background = CoroutineScope(Dispatchers.Default + Job())
    val store =
        SpotifyLibraryStore(
            object : SpotifyLibrary {
                override suspend fun likedSongs(offset: Int) = spotify.likedSongs(offset)

                override suspend fun playlists(
                    folderUri: String?,
                    offset: Int,
                ): SpotifyPage<SpotifyLibraryItem> = error("unused")

                override suspend fun albums(offset: Int): SpotifyPage<SpotifyAlbum> = error("unused")

                override suspend fun artists(offset: Int): SpotifyPage<SpotifyArtist> = error("unused")

                override suspend fun playlist(
                    id: String,
                    offset: Int,
                ): SpotifyPlaylistPage = error("unused")

                override suspend fun album(id: String): SpotifyAlbum = error("unused")

                override suspend fun artist(id: String): SpotifyArtistOverview = error("unused")
            },
            connection,
            background,
        )
    // Long after the likes the fake Spotify dates in its first seconds: bringing them in is copying an old library.
    private var time = 400L * 24 * 60 * 60 * 1000

    fun sync(scope: CoroutineScope) =
        SpotifyLikeSync(
            dao = likes,
            matches = matches,
            remote = spotify,
            resolver = SpotifyTrackResolver(matches, youtube::search, { youtube.songsById(it) }, scope, { time }),
            local = local,
            connection = connection,
            settings = { settings },
            scope = scope,
            now = { time++ },
            onSpotifyChanged = store::likedSongsChanged,
            onLikeOrder = {
                likeOrder = it
                likeDates = it.dates
            },
        )

    val sync = sync(scope)

    fun close() {
        background.cancel()
        database.close()
    }
}

private fun withFile(block: suspend CoroutineScope.(File) -> Unit) =
    runBlocking {
        val path = Files.createTempFile("meld-likes", ".db")
        Files.deleteIfExists(path)
        try {
            block(path.toFile())
        } finally {
            Files.deleteIfExists(path)
        }
    }

/** An app with the account already taken over, as after the first connection state. */
private fun withApp(
    inMemoryMatches: Boolean = false,
    block: suspend App.(SpotifyLikeSync) -> Unit,
) = withFile { file ->
    val app = App(file, this, inMemoryMatches = inMemoryMatches)
    try {
        app.sync.adopt(app.connection.state.value)
        app.block(app.sync)
    } finally {
        app.close()
    }
}

private suspend fun awaitUntil(condition: suspend () -> Boolean) =
    withTimeout(20_000) {
        while (!condition()) delay(20)
    }

class SpotifyLikeSyncTest {
    @Test
    fun bringingInSpotifyLikesIsOffUntilTheUserTurnsItOn() {
        val settings = Settings(MapSettings())
        assertFalse(settings.meldSpotifyLikesPull)
        assertTrue(settings.meldSpotifyLikesPush)
    }

    @Test
    fun likeMadeOfflineSurvivesARestartAndIsSentOnce() =
        withFile { file ->
            val stored = MapSettings()
            var app = App(file, this, stored)
            app.sync.adopt(app.connection.state.value)
            (app.local as FakeLocal).like(1)
            app.spotify.error = SpotifyError.Offline(IOException("no route to host"))
            app.sync.record("yt1", liked = true)
            assertIs<SpotifyError.Offline>(app.sync.flush())
            assertEquals(1, app.sync.status.value.pending)
            app.close()

            // The process died; the next one finds the like where it was left.
            app = App(file, this, stored)
            try {
                (app.local as FakeLocal).like(1)
                app.sync.adopt(app.connection.state.value)
                assertEquals(1, app.sync.status.value.pending)
                assertNull(app.sync.flush())
                assertNull(app.sync.flush())
                assertEquals(listOf(uri(1)), app.spotify.added)
                assertEquals(0, app.sync.status.value.pending)
                assertEquals(setOf("sp1"), app.sync.likedIds.value)
            } finally {
                app.close()
            }
        }

    @Test
    fun oppositeIntentsCollapseBeforeAnythingIsSent() =
        withApp { sync ->
            val local = local as FakeLocal
            local.like(2)
            sync.record("yt2", liked = true)
            local.unlike(2)
            sync.record("yt2", liked = false)
            assertEquals(emptyList(), likes.outboxIds())
            assertNull(sync.flush())

            local.like(3)
            sync.record("yt3", liked = true)
            sync.record("yt3", liked = true)
            assertNull(sync.flush())
            assertEquals(listOf(uri(3)), spotify.added)

            // Spotify has it: un-liked and liked again before sending leaves it there, untouched.
            local.unlike(3)
            sync.record("yt3", liked = false)
            local.like(3)
            sync.record("yt3", liked = true)
            assertNull(sync.flush())
            assertEquals(listOf(uri(3)), spotify.added)
            assertEquals(emptyList(), spotify.removed)
            assertEquals(emptyList(), likes.outboxIds())

            local.unlike(3)
            sync.record("yt3", liked = false)
            assertNull(sync.flush())
            assertEquals(listOf(uri(3)), spotify.removed)
            assertEquals(emptySet(), sync.likedIds.value)
            assertEquals(1, spotify.searches)
        }

    @Test
    fun failuresKeepTheEntryUntilSpotifyAcceptsItAlsoAfterSigningInAgain() =
        withApp { sync ->
            val local = local as FakeLocal
            local.like(1)
            sync.record("yt1", liked = true)
            listOf(
                SpotifyError.Offline(IOException("timeout")),
                SpotifyError.RateLimited(7),
                SpotifyError.Unavailable(503),
                SpotifyError.SessionExpired(),
            ).forEach { error ->
                spotify.error = error
                assertEquals(error, sync.flush())
                assertEquals(1, sync.status.value.pending)
            }
            spotify.error = null

            // The session is gone: nothing is sent, and what the user likes meanwhile is still noted.
            connection.state.value = Expired("Tester")
            sync.adopt(connection.state.value)
            local.like(2)
            sync.record("yt2", liked = true)
            assertNull(sync.flush())
            assertEquals(emptyList(), spotify.added)
            assertEquals(2, sync.status.value.pending)

            connection.state.value = Connected("Tester", null, USER)
            sync.adopt(connection.state.value)
            assertNull(sync.flush())
            assertEquals(listOf(uri(1), uri(2)), spotify.added)
            assertEquals(0, sync.status.value.pending)
        }

    /**
     * Issue 386: Spotify switched off in Meld is not a sign-out. What the sync knows of the account stays, nothing
     * is sent or asked while it is off, and it goes on from where it was when Spotify is switched back on.
     */
    @Test
    fun spotifySwitchedOffKeepsWhatTheSyncKnowsAndSendsNothing() =
        withApp { sync ->
            val local = local as FakeLocal
            spotify.like(5)
            assertTrue(sync.pull())
            assertEquals(USER, settings.meldSpotifyLikesAccount)
            val known = likes.likedTracks()
            assertTrue(known.isNotEmpty())
            val requests = spotify.pageRequests

            connection.state.value = SpotifyConnectionState.Paused("Tester")
            sync.adopt(connection.state.value)
            assertEquals(USER, settings.meldSpotifyLikesAccount, "the account is not forgotten")
            assertEquals(known, likes.likedTracks(), "what was brought in is not forgotten")
            // A like made while Spotify is off stays in Meld: it is neither sent nor kept to be sent.
            local.like(1)
            sync.record("yt1", liked = true)
            assertNull(sync.flush())
            assertFalse(sync.pull())
            assertEquals(emptyList(), spotify.added)
            assertEquals(emptyList(), likes.outboxIds())
            assertEquals(requests, spotify.pageRequests, "Spotify was not asked for anything")

            connection.state.value = Connected("Tester", null, USER)
            sync.adopt(connection.state.value)
            assertEquals(USER, settings.meldSpotifyLikesAccount)
            assertTrue(sync.pull())
            assertEquals(setOf("yt5", "yt1"), songs.keys)
        }

    @Test
    fun anotherAccountNeverReceivesWhatWasMeantForTheFirst() =
        withApp { sync ->
            val local = local as FakeLocal
            spotify.like(5)
            assertTrue(sync.pull())
            local.like(1)
            spotify.error = SpotifyError.Offline(IOException("timeout"))
            sync.record("yt1", liked = true)
            sync.flush()
            spotify.error = null
            spotify.liked.clear()

            // Signed in as someone else straight from an expired session: no sign-out in between.
            connection.state.value = Connected("Other", null, "user-2")
            assertNull(sync.flush())
            assertFalse(sync.pull())
            assertEquals(emptyList(), spotify.added)

            sync.adopt(connection.state.value)
            assertEquals(emptyList(), likes.outboxIds())
            assertEquals(emptyList(), likes.likedTracks())
            assertNull(sync.flush())
            assertTrue(sync.pull())
            assertEquals(emptyList(), spotify.added)
            // The first account's likes stay liked in the app, although the second one's library is empty.
            assertEquals(setOf("yt5", "yt1"), songs.keys)

            spotify.error = SpotifyError.Offline(IOException("timeout"))
            sync.record("yt1", liked = true)
            sync.flush()
            connection.state.value = Disconnected
            sync.adopt(connection.state.value)
            assertEquals(emptyList(), likes.outboxIds())
            assertEquals("", settings.meldSpotifyLikesAccount)
            assertEquals(setOf("yt5", "yt1"), songs.keys)

            // Signed out: nothing is noted for an account that is not there.
            sync.record("yt5", liked = false)
            assertEquals(emptyList(), likes.outboxIds())
        }

    @Test
    fun reverseMatchLikesOnlyAConfidentTrackAndNeverReplacesAStoredMatch() =
        withApp { sync ->
            val local = local as FakeLocal
            local.like(7)
            sync.record("yt7", liked = true)
            assertNull(sync.flush())
            assertEquals(listOf(uri(7)), spotify.added)
            assertEquals("yt7", matches.get("sp7")?.youtubeId)
            assertEquals(MatchConfidence.HIGH, matches.get("sp7")?.confidence)

            // Spotify only has something else under that name: nothing is liked, and the user is told.
            spotify.found = { listOf(track(8).copy(name = "A Different Tune", durationMs = 95_000)) }
            local.like(8)
            sync.record("yt8", liked = true)
            assertNull(sync.flush())
            assertNull(sync.flush())
            assertEquals(listOf(uri(7)), spotify.added)
            assertNull(matches.get("sp8"))
            assertEquals(1, sync.status.value.notFound)
            assertEquals(0, sync.status.value.pending)
            assertEquals(2, spotify.searches)

            // The tracks are already matched to other videos: by playback, and by the user's own choice.
            spotify.found = { listOf(track(it.substringAfterLast(' ').toInt())) }
            matches.saveAutomatic(storedMatch(9, youtubeId = "video9"))
            matches.saveManualOverride(storedMatch(10, youtubeId = "chosen10"))
            local.like(9)
            local.like(10)
            sync.record("yt9", liked = true)
            sync.record("yt10", liked = true)
            assertNull(sync.flush())
            assertEquals(listOf(uri(7), uri(9), uri(10)), spotify.added)
            assertEquals("video9", matches.get("sp9")?.youtubeId)
            assertEquals("chosen10", matches.get("sp10")?.youtubeId)
            assertEquals(true, matches.get("sp10")?.isManualOverride)

            // The un-like still finds the track that was liked for the song.
            local.unlike(9)
            sync.record("yt9", liked = false)
            assertNull(sync.flush())
            assertEquals(listOf(uri(9)), spotify.removed)

            // A song played from Spotify is liked as that track, without a search.
            matches.saveAutomatic(storedMatch(3))
            val searches = spotify.searches
            local.like(3)
            sync.record("yt3", liked = true)
            assertNull(sync.flush())
            assertEquals(uri(3), spotify.added.last())
            assertEquals(searches, spotify.searches)
        }

    @Test
    fun aSongIsLookedUpForAPlaylistAsItIsForALike() =
        withApp { sync ->
            assertEquals("sp7", sync.spotifyTrackFor(ytSong("yt7", "Song 7"))?.id)
            assertEquals("yt7", matches.get("sp7")?.youtubeId)
            assertEquals(MatchConfidence.HIGH, matches.get("sp7")?.confidence)

            // Spotify only has something else under that name: that is not the song.
            spotify.found = { listOf(track(8).copy(name = "A Different Tune", durationMs = 95_000)) }
            assertNull(sync.spotifyTrackFor(ytSong("yt8", "Song 8")))
            assertNull(matches.get("sp8"))

            // The tracks are already matched to other videos, by playback and by the user's own choice: both stay.
            spotify.found = { listOf(track(it.substringAfterLast(' ').toInt())) }
            matches.saveAutomatic(storedMatch(9, youtubeId = "video9"))
            matches.saveManualOverride(storedMatch(10, youtubeId = "chosen10"))
            assertEquals("sp9", sync.spotifyTrackFor(ytSong("yt9", "Song 9"))?.id)
            assertEquals("sp10", sync.spotifyTrackFor(ytSong("yt10", "Song 10"))?.id)
            assertEquals("video9", matches.get("sp9")?.youtubeId)
            assertEquals("chosen10", matches.get("sp10")?.youtubeId)
            assertEquals(true, matches.get("sp10")?.isManualOverride)

            // A song played from Spotify is that track, without a search.
            matches.saveAutomatic(storedMatch(3))
            val searches = spotify.searches
            assertEquals("sp3", sync.spotifyTrackFor(ytSong("yt3", "Song 3"))?.id)
            assertEquals(searches, spotify.searches)
            // Looking a song up likes nothing.
            assertTrue(spotify.added.isEmpty())
        }

    @Test
    fun likesOfTheSameSecondKeepTheOrderOfSpotifysList() =
        withApp { sync ->
            spotify.likeAtOnce(1, 2, 3, 4)
            assertTrue(sync.pull())
            // 4 is listed first on Spotify, so it is the latest of the four.
            assertEquals(listOf("yt4", "yt3", "yt2", "yt1"), likeDates.entries.sortedByDescending { it.value }.map { it.key })
        }

    @Test
    fun aSongHandedOverWithoutItsDurationIsCompletedFromYouTubeBeforeTheSearch() =
        withApp { sync ->
            // What a Speed dial tile holds: no duration and no album, which alone can never be a confident match.
            val bare = ytSong("yt7", "Song 7").copy(duration = null)
            assertEquals("sp7", sync.spotifyTrackFor(bare)?.id)
            assertEquals(MatchConfidence.HIGH, matches.get("sp7")?.confidence)

            // YouTube does not know the video either: still no guess.
            youtube.unloadable += "yt8"
            assertNull(sync.spotifyTrackFor(ytSong("yt8", "Song 8").copy(duration = null)))
        }

    @Test
    fun pullLikesWhatIsNewOnSpotifyAndSendsNothingBack() =
        withApp { sync ->
            spotify.like(1, 2, 3, 4)
            youtube.missing += "Song 2"
            (local as FakeLocal).disliked += "yt4"
            assertTrue(sync.pull())
            // Handed over from the oldest like to the newest.
            assertEquals(listOf("yt1", "yt3"), songs.keys.toList())
            assertEquals(setOf("sp1", "sp2", "sp3", "sp4"), sync.likedIds.value)
            assertEquals(emptyList(), likes.outboxIds())
            assertEquals(emptyList(), spotify.added)
            assertTrue(sync.status.value.syncedAt > 0)
        }

    @Test
    fun pullUnlikesOnlyWhatWasRememberedAndIsGoneAfterACompleteRead() =
        withApp { sync ->
            val local = local as FakeLocal
            spotify.like(1..120)
            assertTrue(sync.pull())
            assertEquals(120, songs.size)
            local.like(500)
            spotify.unlike(5)

            spotify.failAtOffset = 50
            assertFalse(sync.pull(force = true))
            spotify.failAtOffset = null

            // Spotify counts more entries than it returned.
            spotify.reportedTotal = 500
            assertTrue(sync.pull(force = true))
            spotify.reportedTotal = null

            // An entry that cannot be told apart from a liked track.
            spotify.liked += SpotifyTrackItem(null, null, null, null)
            assertTrue(sync.pull(force = true))
            spotify.liked.removeAt(spotify.liked.lastIndex)

            // An empty library where 120 tracks were.
            val library = spotify.liked.toList()
            spotify.liked.clear()
            assertTrue(sync.pull(force = true))
            spotify.liked += library
            assertEquals(121, songs.size)

            // Removed on Spotify, but the user's own like of that song is still waiting to be sent.
            spotify.unlike(6)
            sync.record("yt6", liked = true)

            assertTrue(sync.pull())
            assertEquals((1..120).map { "yt$it" }.toSet() - "yt5" + "yt500", songs.keys)
            assertEquals(emptyList(), spotify.removed)
            assertNull(sync.flush())
            assertEquals(listOf(uri(6)), spotify.added)
        }

    @Test
    fun songSharedByTwoLikedTracksStaysLikedUntilBothAreGone() =
        withApp { sync ->
            youtube.results["Song 11"] = listOf(ytSong("yt10", "Song 11"))
            spotify.like(1, 10, 11)
            assertTrue(sync.pull())
            assertEquals(setOf("yt1", "yt10"), songs.keys)

            spotify.unlike(11)
            assertTrue(sync.pull())
            assertEquals(setOf("yt1", "yt10"), songs.keys)

            spotify.unlike(10)
            assertTrue(sync.pull())
            assertEquals(setOf("yt1"), songs.keys)
        }

    @Test
    fun fiveThousandLikesAreImportedAndMoreThanASqliteStatementHoldsAreRemoved() =
        withApp(inMemoryMatches = true) { sync ->
            spotify.like(1..5_000)
            assertTrue(sync.pull())
            assertEquals(5_000, songs.size)
            assertEquals(100, spotify.pageRequests)
            // Handed over from the oldest like to the newest, so YouTube Music lists them as Spotify does...
            assertEquals((1..5_000).map { "yt$it" }, (local as FakeLocal).added)
            // ...and by Spotify's dates the list reads newest first, however upstream stacked the batches.
            assertEquals(5_000, likeDates.size)
            assertEquals((5_000 downTo 1).map { "yt$it" }, orderLikes((local as FakeLocal).byDateAdded, likeOrder))

            spotify.unlike(1..1_200)
            assertTrue(sync.pull())
            assertEquals((1_201..5_000).map { "yt$it" }.toSet(), songs.keys)
            assertEquals(3_800, sync.likedIds.value.size)
        }

    @Test
    fun unchangedLibraryIsNotReadAgainAndAnUnfinishedImportIs() =
        withApp { sync ->
            spotify.like(1..60)
            assertTrue(sync.pull())
            assertEquals(2, spotify.pageRequests)
            val searches = youtube.calls.size

            assertTrue(sync.pull())
            assertEquals(3, spotify.pageRequests)
            assertEquals(searches, youtube.calls.size)

            spotify.like(61)
            assertTrue(sync.pull())
            assertEquals(5, spotify.pageRequests)
            assertTrue("yt61" in songs)

            assertTrue(sync.pull(force = true))
            assertEquals(7, spotify.pageRequests)

            // YouTube is unreachable: the track stays to be looked up, so the next run reads the list again.
            youtube.failing += "Song 62"
            spotify.like(62)
            assertTrue(sync.pull())
            assertFalse("yt62" in songs)
            youtube.failing.clear()
            val pages = spotify.pageRequests
            assertTrue(sync.pull())
            assertEquals(pages + 2, spotify.pageRequests)
            assertTrue("yt62" in songs)
        }

    @Test
    fun aRequestYouTubesClientDropsDoesNotEndTheImport() =
        withApp { sync ->
            // In the first seconds of every start upstream changes its YouTube session and ends the requests under
            // way with a cancellation. That used to end the import, and with it the sync, until the app was started
            // again, when the same happened: a library that never finished coming in, and its order never worked out.
            spotify.like(1..4)
            youtube.dropped = 3
            assertTrue(sync.pull(), "the import goes on")
            assertEquals(setOf("yt1", "yt2", "yt3", "yt4"), songs.keys)
            assertEquals(0, likes.pendingLikedTrackCount())
        }

    @Test
    fun cachedLikedSongsFollowALikeAndUnlikeWithoutBeingReadAgain() =
        withApp { sync ->
            val local = local as FakeLocal
            spotify.like(1, 2, 3)
            val pager = store.collection(SpotifyCollectionType.LIKED, "").tracks
            pager.loadAll()

            fun shown() =
                pager.state.value.items
                    .map { it.track?.id }
            val pages = spotify.pageRequests

            local.like(7)
            sync.record("yt7", liked = true)
            assertNull(sync.flush())
            assertEquals(listOf("sp7", "sp3", "sp2", "sp1"), shown())
            assertEquals(4, pager.state.value.total)
            assertEquals(setOf("sp7"), sync.likedIds.value)

            local.unlike(7)
            sync.record("yt7", liked = false)
            assertNull(sync.flush())
            assertEquals(listOf("sp3", "sp2", "sp1"), shown())
            assertEquals(3, pager.state.value.total)
            assertEquals(pages, spotify.pageRequests)
        }

    @Test
    fun switchesDecideTheDirection() =
        withApp { sync ->
            val local = local as FakeLocal
            settings.meldSpotifyLikesPull = false
            spotify.like(1)
            assertFalse(sync.pull())
            assertEquals(emptySet(), songs.keys)

            settings.meldSpotifyLikesPush = false
            local.like(2)
            sync.record("yt2", liked = true)
            assertNull(sync.flush())
            assertEquals(emptyList(), likes.outboxIds())
            assertEquals(emptyList(), spotify.added)
        }

    @Test
    fun syncNowSaysWhatItDidInEveryCombinationOfTheSwitches() =
        withApp { sync ->
            val local = local as FakeLocal

            fun status() = sync.status.value

            // To Spotify only: what waits is sent, the date moves, and nothing is read or brought in from Spotify.
            settings.meldSpotifyLikesPull = false
            spotify.like(1)
            local.like(2)
            sync.record("yt2", liked = true)
            assertEquals(0, status().syncedAt)
            sync.sync()
            assertEquals(SpotifyLikeSyncResult.Done(sent = 1), status().result)
            assertFalse(status().syncing)
            assertEquals(listOf(uri(2)), spotify.added)
            assertEquals(setOf("yt2"), songs.keys)
            assertEquals(0, spotify.pageRequests)
            val first = status().syncedAt
            assertTrue(first > 0)

            // Nothing waits: that is an answer too, and it is as recent as the tap.
            sync.sync()
            assertEquals(SpotifyLikeSyncResult.Done(sent = 0), status().result)
            assertTrue(status().syncedAt > first)

            // Spotify cannot be reached: the error is the answer, the like keeps waiting and the date stays.
            local.like(3)
            sync.record("yt3", liked = true)
            spotify.error = SpotifyError.Offline(IOException("no route to host"))
            val before = status().syncedAt
            sync.sync()
            assertIs<SpotifyError.Offline>((status().result as SpotifyLikeSyncResult.Failed).error)
            assertEquals(1, status().pending)
            assertEquals(before, status().syncedAt)
            assertEquals(before, settings.meldSpotifyLikesSyncedAt)
            spotify.error = null

            // Both ways: the like goes out and the Spotify likes come in.
            settings.meldSpotifyLikesPull = true
            sync.sync()
            assertEquals(SpotifyLikeSyncResult.Done(sent = 1), status().result)
            assertEquals(listOf(uri(2), uri(3)), spotify.added)
            assertEquals(setOf("yt1", "yt2", "yt3"), songs.keys)
            assertEquals(0, status().pending)

            // From Spotify only: read again, nothing sent.
            settings.meldSpotifyLikesPush = false
            spotify.like(4)
            sync.sync()
            assertEquals(SpotifyLikeSyncResult.Done(sent = 0), status().result)
            assertTrue("yt4" in songs.keys)
            assertEquals(listOf(uri(2), uri(3)), spotify.added)
            val read = status().syncedAt
            spotify.error = SpotifyError.Unavailable(503)
            sync.sync()
            assertIs<SpotifyError.Unavailable>((status().result as SpotifyLikeSyncResult.Failed).error)
            assertEquals(read, status().syncedAt)
            spotify.error = null

            // Neither: there is nothing to do, and nothing is claimed.
            settings.meldSpotifyLikesPull = false
            val pages = spotify.pageRequests
            sync.sync()
            assertNull(status().result)
            assertFalse(status().syncing)
            assertEquals(read, status().syncedAt)
            assertEquals(pages, spotify.pageRequests)
        }

    /** The real like state of the app, with upstream's YouTube refresh played by its own `replaceLikesFromRemote`. */
    @Test
    fun wiredToTheAppItCoexistsWithTheYouTubeLikeSync() =
        withFile { file ->
            val previous = Settings.sharedOverrideForTest()
            val app = App(file, this, local = SongLikeStateLikes)
            Settings.replaceSharedForTest(app.settings)
            try {
                SongLikeState.awaitPersistence()
                SongLikeState.refreshFromSettings()
                SongLikeState.replaceLikesFromRemote(emptyList())
                val spotify = app.spotify
                val sync = app.sync(app.background)

                fun votes(): Map<String, SongVote> = Json.decodeFromString(app.settings.pendingSongVotesJson)

                suspend fun syncNow() {
                    val pages = spotify.pageRequests
                    sync.syncNow()
                    awaitUntil { spotify.pageRequests > pages && !sync.status.value.syncing }
                }

                spotify.like(1, 2)
                sync.start()
                awaitUntil { SongLikeState.isLiked("yt1") && SongLikeState.isLiked("yt2") && !sync.status.value.syncing }
                // Liked because Spotify said so: a vote for YouTube is queued, and that is what upstream's refresh respects.
                assertEquals(SongVote.LIKE, votes()["yt1"])
                SongLikeState.replaceLikesFromRemote(emptyList())
                assertTrue(SongLikeState.isLiked("yt1"))
                assertTrue(SongLikeState.isLiked("yt2"))

                // YouTube has caught up and brings a like of its own, which Spotify has never heard of.
                SongLikeState.replaceLikesFromRemote(listOf(ytSong("yt1", "Song 1"), ytSong("yt9", "Song 9")))
                syncNow()
                assertTrue(SongLikeState.isLiked("yt1"))
                assertTrue(SongLikeState.isLiked("yt9"))
                assertEquals(emptyList(), spotify.added)

                // The heart in the app.
                SongLikeState.toggleLike(ytSong("yt7", "Song 7"))
                awaitUntil { spotify.added == listOf(uri(7)) }
                SongLikeState.toggleLike(ytSong("yt7", "Song 7"))
                awaitUntil { spotify.removed == listOf(uri(7)) }

                // Removed on Spotify: un-liked here, and that un-like is not taken for the user's.
                spotify.unlike(1)
                syncNow()
                assertFalse(SongLikeState.isLiked("yt1"))
                assertTrue(SongLikeState.isLiked("yt9"))
                delay(200)
                assertEquals(emptyList(), app.likes.outboxIds())
                assertEquals(listOf(uri(7)), spotify.removed)

                // To Spotify only.
                app.settings.meldSpotifyLikesPull = false
                spotify.like(20)
                // Waited for: a "sync now" asked while another is running is dropped, and the one below must not be.
                sync.sync()
                SongLikeState.toggleLike(ytSong("yt8", "Song 8"))
                awaitUntil { spotify.added == listOf(uri(7), uri(8)) }
                assertFalse(SongLikeState.isLiked("yt20"))

                // From Spotify only.
                app.settings.meldSpotifyLikesPull = true
                app.settings.meldSpotifyLikesPush = false
                SongLikeState.toggleLike(ytSong("yt30", "Song 30"))
                syncNow()
                assertTrue(SongLikeState.isLiked("yt20"))
                assertTrue(SongLikeState.isLiked("yt30"))
                assertEquals(listOf(uri(7), uri(8)), spotify.added)
                assertEquals(emptyList(), app.likes.outboxIds())
            } finally {
                LocalVotes.listener = null
                app.close()
                SongLikeState.awaitPersistence()
                Settings.replaceSharedForTest(previous)
                if (previous != null) SongLikeState.refreshFromSettings()
            }
        }

    @Test
    fun aTrackLikedFromItsSpotifyRowIsLikedOnSpotifyAndBroughtIn() =
        withApp { sync ->
            sync.setLiked(track(5), liked = true)
            awaitUntil { "yt5" in songs }
            assertEquals(listOf(uri(5)), spotify.added)
            assertEquals(setOf("sp5"), sync.likedIds.value)

            sync.setLiked(track(5), liked = false)
            awaitUntil { "yt5" !in songs }
            assertEquals(listOf(uri(5)), spotify.removed)
            assertEquals(emptySet(), sync.likedIds.value)
        }

    @Test
    fun aTrackLikedFromItsSpotifyRowStaysOnSpotifyWhenLikesAreNotBroughtIn() =
        withApp { sync ->
            settings.meldSpotifyLikesPull = false
            sync.setLiked(track(5), liked = true)
            awaitUntil { sync.likedIds.value == setOf("sp5") }
            assertEquals(listOf(uri(5)), spotify.added)
            assertTrue(songs.isEmpty())
        }

    @Test
    fun aSongLikedHereWhoseMatchIsNotSureIsStillPlacedBySpotifysDate() =
        withApp { sync ->
            val local = local as FakeLocal
            // An older version liked yt7 for the track sp7. Today that match is not sure enough to like a song for,
            // so the liked track is kept without one; the song is among the likes all the same.
            local.like(7)
            spotify.like(1, 2, 7)
            assertTrue(sync.pull(force = true))
            val row = likes.likedTrack("sp7")!!
            likes.putLikedTracks(listOf(row.copy(youtubeId = null, origin = LikeOrigin.UNKNOWN)))
            matches.delete("sp7")
            matches.insertIfAbsent(
                SpotifyMatchEntity("sp7", "yt7", 0.7, MatchConfidence.LOW, false, 1, 0, 0, "Song 7", listOf("Artist"), null, null, null, null),
            )

            // Spotify's list as it was is not read again: a new like there has it read.
            spotify.like(3)
            assertTrue(sync.pull())
            // Dated, and placed as a copy; the liked track itself still has no song.
            assertEquals(row.addedAt, likeOrder.dates["yt7"])
            assertEquals(LikeOrigin.COPIED, likeOrder.origins["yt7"])
            assertNull(likes.likedTrack("sp7")?.youtubeId)
            // Liked on Spotify after sp1 and sp2 and before sp3: between them, wherever upstream has it.
            assertEquals(listOf("yt3", "yt7", "yt2", "yt1"), orderLikes(local.order(), likeOrder))

            // Not a like Meld made: taking the track off Spotify leaves the song liked here.
            spotify.unlike(7)
            assertTrue(sync.pull(force = true))
            assertTrue("yt7" in songs)
            assertNull(likeOrder.dates["yt7"])
        }

    @Test
    fun aDeviceSetUpAgainStillKnowsWhenItsLibraryCameIn() =
        withFile { file ->
            val day = 24L * 60 * 60 * 1000
            val local = FakeLocal()
            val first = App(file, this, local = local)
            val noted: Long
            val onSpotify: List<SpotifyTrackItem>
            try {
                first.sync.adopt(first.connection.state.value)
                // A library of old likes, and one made three weeks before Meld came (the app's clock starts at day 400).
                first.spotify.like(1..12)
                first.spotify.likeAt(380 * day, 13)
                assertTrue(first.sync.pull(force = true))
                noted = first.settings.meldSpotifyLikesFirstImportAt
                assertTrue(noted > 0)
                assertTrue(first.likeOrder.spotifyInUse)
                onSpotify = first.spotify.liked.toList()
            } finally {
                first.close()
            }

            // The app is installed again: Android brings the database back, and the settings are new.
            val again = App(file, this, stored = MapSettings(), local = local)
            try {
                again.spotify.liked += onSpotify
                assertEquals(0L, again.settings.meldSpotifyLikesFirstImportAt)
                again.sync.adopt(again.connection.state.value)
                // Every liked track is known, so nothing comes in for the first time again: the day is told from the matches.
                val told = again.settings.meldSpotifyLikesFirstImportAt
                assertTrue(told > 0, "the day the library came in is on record again")
                assertTrue(kotlin.math.abs(told - noted) < day, "and it is the day it came in")
                assertTrue(again.likeOrder.spotifyInUse)
                assertEquals(first.likeOrder.origins, again.likeOrder.origins)

                // Reading Spotify again changes none of it.
                assertTrue(again.sync.pull(force = true))
                assertEquals(told, again.settings.meldSpotifyLikesFirstImportAt)
                assertTrue(again.likeOrder.spotifyInUse)
            } finally {
                again.close()
            }
        }

    @Test
    fun aTrackThatCannotBeLookedUpDoesNotHoldUpTheOrderOfTheOthers() =
        withFile { file ->
            val day = 24L * 60 * 60 * 1000
            val local = FakeLocal()
            // Liked on YouTube Music before Meld came, nobody knows when; number 3 is liked on Spotify too.
            listOf(3, 90, 91).forEach(local::like)
            val onSpotify: List<SpotifyTrackItem>
            val first = App(file, this, local = local)
            try {
                first.sync.adopt(first.connection.state.value)
                first.spotify.like(1..14)
                first.spotify.likeAt(380 * day, 15)
                // The lookup of one track fails, every time.
                first.youtube.failing += "Song 7"
                first.sync.pull(force = true)
                assertEquals(1, first.likes.pendingLikedTrackCount())
                assertEquals(LikeOrigin.OWN, first.likeOrder.origins["yt3"], "told without waiting for the track that is left")
                assertTrue(first.likeOrder.spotifyInUse)
                onSpotify = first.spotify.liked.toList()
            } finally {
                first.close()
            }

            // The note of the day the library came in is lost, and the track still cannot be looked up.
            val again = App(file, this, stored = MapSettings(), local = local)
            try {
                again.spotify.liked += onSpotify
                again.youtube.failing += "Song 7"
                again.sync.adopt(again.connection.state.value)
                again.sync.pull(force = true)
                assertEquals(1, again.likes.pendingLikedTrackCount())
                assertTrue(again.settings.meldSpotifyLikesFirstImportAt > 0)
                assertTrue(again.likeOrder.spotifyInUse)
                // The library by Spotify's dates, then what was liked on YouTube before it and has no date.
                val shown = orderLikes(local.order(), again.likeOrder)
                assertEquals((15 downTo 1).filter { it != 7 }.map { "yt$it" } + listOf("yt91", "yt90"), shown)
                assertTrue("waiting=1" in again.sync.orderReport("test"))
            } finally {
                again.close()
            }
        }

    @Test
    fun theOriginOfEachLikeIsKeptWithItAndGivesTheOrderOfTheLikedSongs() =
        withApp { sync ->
            val local = local as FakeLocal
            // Liked on YouTube Music long before; Spotify has it too, among likes made there years ago.
            local.like(9)
            spotify.like(1, 2, 9)
            assertTrue(sync.pull(force = true))
            assertEquals(mapOf("yt1" to LikeOrigin.COPIED, "yt2" to LikeOrigin.COPIED, "yt9" to LikeOrigin.OWN), likeOrder.origins)

            // A like made in Meld goes to Spotify with the date of now: the two agree.
            local.like(5)
            sync.record("yt5", liked = true)
            assertNull(sync.flush())
            assertEquals(LikeOrigin.ANCHOR, likeOrder.origins["yt5"])
            assertEquals(LikeOrigin.ANCHOR, likes.likedTrack("sp5")?.origin)

            // Reading Spotify again corrects the date and leaves the origin.
            assertTrue(sync.pull(force = true))
            assertEquals(LikeOrigin.ANCHOR, likes.likedTrack("sp5")?.origin)
            assertEquals(LikeOrigin.OWN, likes.likedTrack("sp9")?.origin)

            // Upstream has the copied likes on top; the user's own come first, then Spotify's by date.
            assertEquals(listOf("yt1", "yt2", "yt5", "yt9"), local.order())
            assertEquals(listOf("yt5", "yt9", "yt2", "yt1"), orderLikes(local.order(), likeOrder))
        }
}
