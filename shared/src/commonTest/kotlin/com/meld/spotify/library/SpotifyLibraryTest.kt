package com.meld.spotify.library

import com.metrolist.shared.model.SongItem
import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyArtistOverview
import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyConnectionState.Connected
import com.meld.spotify.SpotifyConnectionState.Disconnected
import com.meld.spotify.SpotifyConnectionState.Expired
import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyFolder
import com.meld.spotify.SpotifyLibraryItem
import com.meld.spotify.SpotifyPage
import com.meld.spotify.SpotifyPlaylist
import com.meld.spotify.SpotifyPlaylistPage
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.SpotifyTrackItem
import com.meld.spotify.download.SongDownloads
import com.meld.spotify.download.SpotifyDownloads
import com.meld.spotify.download.SpotifyKeptDownloads
import com.meld.spotify.playback.FakeMatchDao
import com.meld.spotify.playback.FakeYouTube
import com.meld.spotify.playback.SpotifyPlayback
import com.meld.spotify.playback.SpotifyTrackResolver
import com.meld.spotify.playback.tracks as spotifyTracks
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.screens.LibraryFilter
import com.metrolist.shared.ui.screens.LibrarySortType
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

private class FakeConnection(
    initial: SpotifyConnectionState = Connected("Tester", null),
) : SpotifyConnection {
    override val state = MutableStateFlow(initial)

    override fun login(spDc: String) = Unit

    override fun logout() = Unit

    override fun refresh() = Unit
}

private fun track(
    number: Int,
    playable: Boolean? = null,
) = SpotifyTrack("t$number", "spotify:track:t$number", "Track $number", emptyList(), null, 1000, false, playable = playable)

private fun entry(track: SpotifyTrack?) = SpotifyTrackItem(null, track?.uri, null, track)

private class FakeLibrary(
    private val pageSize: Int = 2,
) : SpotifyLibrary {
    var calls = 0
    var failAt: Int? = null
    var names = listOf("Delta", "alpha", "Charlie", "bravo", "Echo")
    var tracks = List(5) { entry(track(it)) }

    private fun <T> page(
        all: List<T>,
        offset: Int,
    ): SpotifyPage<T> {
        calls++
        if (offset == failAt) throw SpotifyError.Offline(RuntimeException("socket closed"))
        val end = minOf(offset + pageSize, all.size)
        return SpotifyPage(all.subList(offset, end), all.size, end.takeIf { it < all.size })
    }

    override suspend fun playlists(
        folderUri: String?,
        offset: Int,
    ): SpotifyPage<SpotifyLibraryItem> {
        val items =
            names.map { SpotifyLibraryItem.Playlist(SpotifyPlaylist(it, "spotify:playlist:$it", it, ownerName = "Owner of $it")) } +
                SpotifyLibraryItem.Folder(SpotifyFolder("spotify:folder:f1", "Folder", 3))
        return page(if (folderUri == "spotify:folder:f1") items.take(1) else items, offset)
    }

    override suspend fun albums(offset: Int) = page(listOf(SpotifyAlbum("al1", "spotify:album:al1", "Album")), offset)

    override suspend fun artists(offset: Int) = page(listOf(SpotifyArtist("a1", "spotify:artist:a1", "Artist")), offset)

    override suspend fun newReleases(offset: Int) = page(List(5) { SpotifyAlbum("new$it", "spotify:album:new$it", "Release $it") }, offset)

    override suspend fun likedSongs(offset: Int) = page(tracks, offset)

    override suspend fun playlist(
        id: String,
        offset: Int,
    ) = SpotifyPlaylistPage(
        SpotifyPlaylist(id, "spotify:playlist:$id", "Mix", ownerName = "Tester", trackCount = tracks.size),
        page(tracks, offset),
    )

    override suspend fun album(id: String): SpotifyAlbum {
        calls++
        return SpotifyAlbum(id, "spotify:album:$id", "Album", tracks = tracks.mapNotNull { it.track })
    }

    override suspend fun artist(id: String): SpotifyArtistOverview {
        calls++
        return SpotifyArtistOverview(SpotifyArtist(id, "spotify:artist:$id", "Artist"), tracks.mapNotNull { it.track }, emptyList())
    }
}

private class FakePlayback : SpotifyPlayback {
    var tracks = emptyList<SpotifyTrack>()
    var startIndex = -1
    var then = emptyList<SongItem>()
    var shuffle = false
    var more: (suspend () -> List<SpotifyTrack>?)? = null
    val queued = mutableListOf<String>()

    override fun play(
        tracks: List<SpotifyTrack>,
        startIndex: Int,
        title: String?,
        shuffle: Boolean,
        then: List<SongItem>,
        source: String?,
        more: (suspend () -> List<SpotifyTrack>?)?,
    ) {
        this.tracks = tracks
        this.then = then
        this.startIndex = startIndex
        this.shuffle = shuffle
        this.more = more
    }

    override fun playNext(tracks: List<SpotifyTrack>) {
        queued += tracks.map { "next:${it.id}" }
    }

    override fun addToQueue(tracks: List<SpotifyTrack>) {
        queued += tracks.map { "queue:${it.id}" }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private class Fixture(
    test: TestScope,
    val library: FakeLibrary = FakeLibrary(),
    val connection: FakeConnection = FakeConnection(),
) {
    val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(test.testScheduler))
    val store = SpotifyLibraryStore(library, connection, scope)
    val playback = FakePlayback()

    fun folderScreen(folderUri: String = "spotify:folder:big") = SpotifyFolderViewModel(scope, store, connection, folderUri)

    fun inLibrary() = SpotifyInLibrary(scope, store, connection)

    fun tracksScreen(
        type: SpotifyCollectionType = SpotifyCollectionType.PLAYLIST,
        playback: SpotifyPlayback? = this.playback,
    ) = SpotifyTracksViewModel(scope, store, connection, playback, type, "p1")
}

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyLibraryTest {
    private fun test(body: suspend Fixture.() -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val fixture = Fixture(this)
            fixture.body()
            fixture.scope.cancel()
        }

    private val List<SpotifyTrack>.ids get() = map { it.id }

    @Test
    fun everyNewReleaseIsListedLikeAFolder() =
        test {
            val screen = folderScreen(SpotifyHomeShelf.NEW_RELEASES_LIST)
            val entries = screen.state.value.entries
            assertEquals(List(5) { "Release $it" }, entries.map { it.name })
            assertEquals(setOf(SpotifyLibraryEntryKind.ALBUM), entries.map { it.kind }.toSet())
            screen.setQuery("release 3")
            assertEquals(listOf("new3"), screen.state.value.entries.map { it.id })
        }

    @Test
    fun aMixMadeByMeldIsATrackListLikeAnyOther() =
        runTest(UnconfinedTestDispatcher()) {
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val connection = FakeConnection()
            val asked = mutableListOf<String>()
            val store =
                SpotifyLibraryStore(FakeLibrary(), connection, scope, mixes = { id ->
                    asked += id
                    SpotifyMix("Muse mix", "image://muse", listOf(track(1), track(2))).takeIf { id == "artist-muse" }
                })
            val playback = FakePlayback()
            val screen = SpotifyTracksViewModel(scope, store, connection, playback, SpotifyCollectionType.MIX, "artist-muse")
            assertEquals(listOf("t1", "t2"), screen.state.value.tracks.items.mapNotNull { it.track?.id })
            assertEquals("Muse mix", screen.state.value.info?.title)
            screen.play(1)
            assertEquals(listOf("t1", "t2"), playback.tracks.map { it.id })
            assertEquals(1, playback.startIndex)
            // Made once and kept for the session; a mix there is nothing to make of is an empty list, not an error.
            SpotifyTracksViewModel(scope, store, connection, playback, SpotifyCollectionType.MIX, "artist-muse")
            assertEquals(listOf("artist-muse"), asked)
            val none = SpotifyTracksViewModel(scope, store, connection, playback, SpotifyCollectionType.MIX, "likes")
            assertTrue(none.state.value.tracks.items.isEmpty())
            assertNull(none.state.value.tracks.error)
            scope.cancel()
        }

    @Test
    fun folderIsReadToTheLastPage() =
        test {
            val state = folderScreen().state.value
            assertEquals(6, state.entries.size)
            assertTrue(state.list.complete)
            assertEquals(3, library.calls)
            assertEquals(SpotifyLibraryEntryKind.FOLDER, state.entries.last().kind)
        }

    @Test
    fun aScreenThatLeavesStopsListeningAndComingBackFindsItsListLoaded() =
        test {
            // The store listens to the connection for as long as the app runs; a screen only while it is shown.
            assertEquals(1, connection.state.subscriptionCount.value)
            val shown = CoroutineScope(scope.coroutineContext + SupervisorJob())
            val screen = SpotifyTracksViewModel(shown, store, connection, playback, SpotifyCollectionType.PLAYLIST, "p1")
            screen.loadMore()
            assertEquals(4, screen.state.value.tracks.items.size)
            assertTrue(connection.state.subscriptionCount.value > 1)
            val calls = library.calls

            shown.cancel()
            assertEquals(1, connection.state.subscriptionCount.value)

            // Before any coroutine of the new screen has run: its first frame already has the list.
            val idle = CoroutineScope(StandardTestDispatcher() + SupervisorJob())
            val firstFrame = SpotifyTracksViewModel(idle, store, connection, playback, SpotifyCollectionType.PLAYLIST, "p1").state.value
            assertEquals(4, firstFrame.tracks.items.size)
            assertEquals("Mix", firstFrame.info?.title)
            idle.cancel()

            val back = tracksScreen()
            assertEquals(4, back.state.value.tracks.items.size)
            assertEquals(calls, library.calls)
            back.loadMore()
            assertEquals(5, back.state.value.tracks.items.size)
            // The screen that left saw none of it.
            assertEquals(4, screen.state.value.tracks.items.size)
        }

    @Test
    fun aFolderComesBackWithTheSortAndSearchItWasLeftWith() =
        test {
            val shown = CoroutineScope(scope.coroutineContext + SupervisorJob())
            val screen = SpotifyFolderViewModel(shown, store, connection, "spotify:folder:big")
            screen.setSort(byName = true, descending = true)
            screen.setQuery("a")
            val left = screen.state.value
            val calls = library.calls
            shown.cancel()

            val idle = CoroutineScope(StandardTestDispatcher() + SupervisorJob())
            val back = SpotifyFolderViewModel(idle, store, connection, "spotify:folder:big", left.byName to left.descending, left.query)
            idle.cancel()
            assertEquals(left.entries, back.state.value.entries)
            assertEquals(
                listOf("Delta", "Charlie", "bravo", "alpha"),
                back.state.value.entries
                    .map { it.name },
            )
            assertEquals(calls, library.calls)
        }

    @Test
    fun failedPageKeepsWhatWasLoadedAndRetryContinues() =
        test {
            library.failAt = 2
            val screen = folderScreen()
            assertEquals(2, screen.state.value.entries.size)
            assertIs<SpotifyError.Offline>(screen.state.value.list.error)

            library.failAt = null
            screen.retry()
            assertEquals(6, screen.state.value.entries.size)
            assertNull(screen.state.value.list.error)
        }

    @Test
    fun searchAndSortWorkOnTheLoadedItems() =
        test {
            val screen = folderScreen()
            assertEquals(
                "Delta",
                screen.state.value.entries
                    .first()
                    .name,
            )

            screen.setSort(byName = true, descending = false)
            assertEquals(
                listOf("alpha", "bravo", "Charlie", "Delta", "Echo", "Folder"),
                screen.state.value.entries
                    .map { it.name },
            )
            screen.setSort(byName = true, descending = true)
            assertEquals(
                "Folder",
                screen.state.value.entries
                    .first()
                    .name,
            )

            screen.setQuery(" CHAR ")
            assertEquals(
                listOf("Charlie"),
                screen.state.value.entries
                    .map { it.name },
            )
            screen.setQuery("owner of e")
            assertEquals(
                listOf("Echo"),
                screen.state.value.entries
                    .map { it.name },
            )
            assertEquals(6, screen.state.value.list.items.size)
        }

    @Test
    fun refreshReplacesTheWholeListAndAFailedRefreshKeepsIt() =
        test {
            val screen = folderScreen()
            library.names = listOf("Zulu", "Yankee", "Xray")
            library.failAt = 0
            screen.refresh()
            assertEquals(6, screen.state.value.entries.size)
            assertIs<SpotifyError.Offline>(screen.state.value.list.error)

            library.failAt = null
            screen.refresh()
            assertEquals(
                listOf("Zulu", "Yankee", "Xray", "Folder"),
                screen.state.value.entries
                    .map { it.name },
            )
            assertTrue(screen.state.value.list.complete)
            assertEquals(false, screen.state.value.list.refreshing)
        }

    @Test
    fun foldersHaveTheirOwnLists() =
        test {
            assertEquals(
                6,
                folderScreen()
                    .state.value.entries.size,
            )
            assertEquals(
                listOf("Delta"),
                folderScreen("spotify:folder:f1")
                    .state.value.entries
                    .map { it.name },
            )
        }

    @Test
    fun expiredSessionAsksNothingAndReconnectingLoads() =
        runTest(UnconfinedTestDispatcher()) {
            val fixture = Fixture(this, connection = FakeConnection(Expired("Tester")))
            val library = fixture.folderScreen()
            val tracks = fixture.tracksScreen()
            assertIs<Expired>(library.state.value.session)
            assertIs<Expired>(tracks.state.value.session)
            assertEquals(0, fixture.library.calls)

            fixture.connection.state.value = Connected("Tester", null)
            assertIs<Connected>(library.state.value.session)
            assertEquals(6, library.state.value.entries.size)
            assertEquals(2, tracks.state.value.tracks.items.size)
            fixture.scope.cancel()
        }

    @Test
    fun reopeningReusesTheSessionCacheUntilTheAccountChanges() =
        test {
            folderScreen()
            tracksScreen()
            val calls = library.calls
            assertEquals(
                6,
                folderScreen()
                    .state.value.entries.size,
            )
            assertEquals(
                2,
                tracksScreen()
                    .state.value.tracks.items.size,
            )
            assertEquals(calls, library.calls)

            connection.state.value = Disconnected
            connection.state.value = Connected("Someone else", null)
            assertEquals(
                6,
                folderScreen()
                    .state.value.entries.size,
            )
            assertTrue(library.calls > calls)
        }

    @Test
    fun tracksLoadPageByPageAndAFailedPageIsRetried() =
        test {
            val screen = tracksScreen()
            assertEquals(2, screen.state.value.tracks.items.size)
            assertEquals(
                "Mix",
                screen.state.value.info
                    ?.title,
            )
            assertEquals(
                5,
                screen.state.value.info
                    ?.trackCount,
            )

            library.failAt = 2
            screen.loadMore()
            assertEquals(2, screen.state.value.tracks.items.size)
            assertIs<SpotifyError.Offline>(screen.state.value.tracks.error)

            library.failAt = null
            screen.loadMore()
            screen.loadMore()
            assertEquals(5, screen.state.value.tracks.items.size)
            assertTrue(screen.state.value.tracks.complete)
            assertNull(screen.state.value.tracks.error)
        }

    @Test
    fun playStartsAtTheTappedTrackAndMoreFollowsTheSource() =
        runTest(UnconfinedTestDispatcher()) {
            val library = FakeLibrary(pageSize = 4)
            library.tracks =
                listOf(entry(track(0)), entry(null), entry(track(2, playable = false)), entry(track(3))) +
                listOf(entry(null), entry(null), entry(null), entry(null)) +
                listOf(entry(track(8)), entry(track(9)))
            val fixture = Fixture(this, library)
            val screen = fixture.tracksScreen()

            // An entry that is no track cannot be played.
            screen.play(itemIndex = 1)
            assertEquals(-1, fixture.playback.startIndex)

            // A track Spotify no longer plays can: the song comes from YouTube Music.
            screen.play(itemIndex = 2)
            assertEquals(listOf("t0", "t2", "t3"), fixture.playback.tracks.ids)
            assertEquals(1, fixture.playback.startIndex)

            screen.play(itemIndex = 3, title = "Mix")
            assertEquals(listOf("t0", "t2", "t3"), fixture.playback.tracks.ids)
            assertEquals(2, fixture.playback.startIndex)

            val more = fixture.playback.more!!
            library.failAt = 8
            assertFailsWith<SpotifyError> { more() }
            library.failAt = null
            // The page of entries that are no tracks is skipped rather than taken for the end.
            assertEquals(listOf("t8", "t9"), more()?.ids)
            assertNull(more())
            assertEquals(10, screen.state.value.tracks.items.size)
            fixture.scope.cancel()
        }

    @Test
    fun shuffleLoadsEverythingFirst() =
        test {
            val screen = tracksScreen()
            screen.shuffle()
            assertEquals(5, playback.tracks.size)
            assertTrue(playback.shuffle)
            assertEquals(false, screen.state.value.preparingShuffle)

            screen.playNext(track(1))
            screen.addToQueue(track(2))
            assertEquals(listOf("next:t1", "queue:t2"), playback.queued)
        }

    @Test
    fun albumsAndArtistsAreTrackListsTooAndWorkWithoutPlayback() =
        test {
            val album = tracksScreen(SpotifyCollectionType.ALBUM, playback = null)
            assertEquals(5, album.state.value.tracks.items.size)
            assertTrue(album.state.value.tracks.complete)
            assertEquals(false, album.canPlay)
            album.play(0)
            album.shuffle()

            val artist = tracksScreen(SpotifyCollectionType.ARTIST)
            assertEquals(
                "Artist",
                artist.state.value.info
                    ?.title,
            )
            artist.play()
            assertEquals(0, playback.startIndex)
            assertEquals(5, playback.tracks.size)
            assertNull(playback.more!!())
        }
}

/** The Spotify rows of the app's own library screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyInLibraryTest {
    private fun test(
        connection: FakeConnection = FakeConnection(),
        body: suspend Fixture.() -> Unit,
    ) = runTest(UnconfinedTestDispatcher()) {
        val fixture = Fixture(this, connection = connection)
        fixture.body()
        fixture.scope.cancel()
    }

    private val liked = "Liked Songs"
    private val own = listOf(PlaylistItem("yt1", "beta", null), PlaylistItem("yt2", "Dune", null))

    private fun SpotifyInLibraryState.names(
        filter: LibraryFilter?,
        spotifyOnly: Boolean = false,
        query: String = "",
    ) = entries(filter, spotifyOnly, query, liked).map { it.name }

    /** Every cell in order: the name of a Spotify row, or the title of one of [own]. */
    private fun LibraryCells.names() = List(size) { entry(it)?.name ?: own[index(it)].title }

    /** Issue 385: with the listener's switch off, the Library's own list has nothing of Spotify's; the Spotify filter does. */
    @Test
    fun withSpotifyKeptOutOfTheLibraryListItsItemsShowOnlyUnderTheSpotifyFilter() =
        test {
            val state = inLibrary().state.value
            assertTrue(state.entries(null, spotifyOnly = false, query = "", likedTitle = liked).isNotEmpty())
            LibraryFilter.entries.plus(null).forEach { filter ->
                assertEquals(emptyList(), state.entries(filter, spotifyOnly = false, query = "", likedTitle = liked, mixedIn = false), "$filter")
            }
            assertEquals(
                state.entries(null, spotifyOnly = true, query = "", likedTitle = liked),
                state.entries(null, spotifyOnly = true, query = "", likedTitle = liked, mixedIn = false),
            )
        }

    /** Issue 386: switched off, an account that is still signed in gives the Library nothing and no Spotify filter. */
    @Test
    fun spotifySwitchedOffLeavesTheLibraryWithoutSpotify() =
        test {
            val paused = inLibrary().state.value.copy(session = SpotifyConnectionState.Paused("Tester"))
            assertEquals(false, paused.available)
            assertEquals(emptyList(), paused.entries(null, spotifyOnly = true, query = "", likedTitle = liked))
            assertEquals(false, paused.loading(null))
        }

    @Test
    fun everyListIsReadToTheEndAndTheSpotifyFilterShowsOnlySpotifyItems() =
        test {
            val state = inLibrary().state.value
            assertTrue(state.playlists.complete && state.albums.complete && state.artists.complete)
            assertEquals(false, state.loading(null))
            val entries = state.entries(null, spotifyOnly = true, query = "", likedTitle = liked)
            assertEquals(
                listOf(liked, "Delta", "alpha", "Charlie", "bravo", "Echo", "Folder", "Album", "Artist"),
                entries.map { it.name },
            )
            // The host passes none of its own items under the Spotify filter.
            val cells = libraryCells(emptyList(), entries, LibrarySortType.PLAYTIME, descending = false)
            assertEquals(entries, List(cells.size) { cells.entry(it) })
            assertTrue((0 until cells.size).all { cells.index(it) == -1 && cells.key(it) != null })
        }

    @Test
    fun eachKindAppearsUnderItsOwnFilter() =
        test {
            val state = inLibrary().state.value
            assertEquals(listOf(liked, "Delta", "alpha", "Charlie", "bravo", "Echo", "Folder"), state.names(LibraryFilter.PLAYLISTS))
            assertEquals(listOf("Album"), state.names(LibraryFilter.ALBUMS))
            assertEquals(listOf("Artist"), state.names(LibraryFilter.ARTISTS))
            assertEquals(emptyList(), state.names(LibraryFilter.TRACKS))
            assertEquals(listOf(liked), state.names(LibraryFilter.TRACKS, spotifyOnly = true))
            assertEquals(emptyList(), state.names(LibraryFilter.PODCASTS))
        }

    @Test
    fun sortingByNameMergesAndEveryOtherSortKeepsEveryItem() =
        test {
            val entries = inLibrary().state.value.entries(LibraryFilter.PLAYLISTS, false, "", liked)
            assertEquals(
                listOf(liked, "alpha", "beta", "bravo", "Charlie", "Delta", "Dune", "Echo", "Folder"),
                libraryCells(own, entries, LibrarySortType.NAME, descending = false).names(),
            )
            assertEquals(
                listOf(liked, "Folder", "Echo", "Dune", "Delta", "Charlie", "bravo", "beta", "alpha"),
                libraryCells(own.reversed(), entries, LibrarySortType.NAME, descending = true).let { cells ->
                    List(cells.size) { cells.entry(it)?.name ?: own.reversed()[cells.index(it)].title }
                },
            )
            // Any other sort: Spotify's order first, then the app's own items as it sorted them.
            assertEquals(
                listOf(liked, "Delta", "alpha", "Charlie", "bravo", "Echo", "Folder", "beta", "Dune"),
                libraryCells(own, entries, LibrarySortType.PLAYTIME, descending = true).names(),
            )
        }

    @Test
    fun searchMatchesSpotifyItems() =
        test {
            val state = inLibrary().state.value
            assertEquals(listOf("Charlie"), state.names(null, query = " CHAR "))
            assertEquals(listOf("Echo"), state.names(null, query = "owner of e"))
            assertEquals(listOf(liked), state.names(null, query = "liked"))
            assertEquals(emptyList(), state.names(null, query = "nothing like this"))
        }

    @Test
    fun expiredSessionKeepsTheFilterButAsksSpotifyNothing() =
        test(FakeConnection(Expired("Tester"))) {
            val spotify = inLibrary()
            val state = spotify.state.value
            assertTrue(state.available)
            assertEquals(emptyList(), state.names(null, spotifyOnly = true))
            assertEquals(false, state.loading(null))
            assertNull(state.error(null))
            spotify.refresh()
            assertEquals(0, library.calls)

            connection.state.value = Connected("Tester", null)
            assertEquals(
                9,
                spotify.state.value
                    .names(null)
                    .size,
            )

            connection.state.value = Disconnected
            assertEquals(false, spotify.state.value.available)
        }

    @Test
    fun aSpotifyFailureLeavesTheOwnItemsIntactAndRetryContinues() =
        test {
            library.failAt = 2
            val spotify = inLibrary()
            val failed = spotify.state.value
            assertIs<SpotifyError.Offline>(failed.error(null))
            assertIs<SpotifyError.Offline>(failed.error(LibraryFilter.PLAYLISTS))
            assertNull(failed.error(LibraryFilter.ALBUMS))
            assertEquals(listOf(liked, "Delta", "alpha", "Album", "Artist"), failed.names(null))
            val cells = libraryCells(own, failed.entries(null, false, "", liked), LibrarySortType.PLAYTIME, descending = false, hasStatus = true)
            assertEquals(listOf(0, 1), (0 until cells.size).map(cells::index).filter { it >= 0 })
            assertEquals(false, cells.isEmpty)

            library.failAt = null
            spotify.retry()
            assertNull(spotify.state.value.error(null))
            assertEquals(
                9,
                spotify.state.value
                    .names(null)
                    .size,
            )
        }

    @Test
    fun refreshReloadsEveryList() =
        test {
            val spotify = inLibrary()
            library.names = listOf("Zulu")
            spotify.refresh()
            assertEquals(listOf(liked, "Zulu", "Folder", "Album", "Artist"), spotify.state.value.names(null))
        }

    @Test
    fun theSpotifyFilterIsRememberedAcrossRestarts() {
        val stored = MapSettings()
        assertEquals(false, Settings(stored).meldLibrarySpotifyOnly)
        Settings(stored).meldLibrarySpotifyOnly = true
        assertTrue(Settings(stored).meldLibrarySpotifyOnly)
    }

    @Test
    fun aKeptListDownloadsWhatIsAddedToItAndStopsWhenNoLongerKept() =
        runTest {
            val settings = Settings(MapSettings())
            val youtube = FakeYouTube()
            val matches = FakeMatchDao()
            val queued = mutableListOf<String>()
            val library = FakeLibrary().apply { tracks = spotifyTracks(1..3).map(::entry) }

            // One run of the app: the lists are read afresh in each.
            fun run(): SpotifyKeptDownloads {
                val fixture = Fixture(this, library)
                val downloads =
                    SpotifyDownloads(
                        SpotifyTrackResolver(matches, youtube::search, youtube::songsById, fixture.scope, { 0 }),
                        SongDownloads { songs ->
                            val fresh = songs.map { it.id }.filterNot { it in queued }
                            queued += fresh
                            fresh.size
                        },
                    )
                return SpotifyKeptDownloads(fixture.store, downloads, fixture.connection, { settings }, fixture.scope, startDelay = Duration.ZERO)
            }

            var kept = run()
            kept.start()
            advanceTimeBy(1_000)
            assertEquals(emptyList(), queued)

            kept.set(SpotifyCollectionType.PLAYLIST, "p1", kept = true)
            advanceTimeBy(1_000)
            assertEquals(listOf("yt1", "yt2", "yt3"), queued)
            assertEquals(setOf("PLAYLIST:p1"), kept.keys.value)

            // A track is added on Spotify; the next start downloads it.
            library.tracks = spotifyTracks(1..4).map(::entry)
            kept = run()
            kept.start()
            advanceTimeBy(1_000)
            assertEquals(listOf("yt1", "yt2", "yt3", "yt4"), queued)

            kept.set(SpotifyCollectionType.PLAYLIST, "p1", kept = false)
            library.tracks = spotifyTracks(1..5).map(::entry)
            kept = run()
            kept.start()
            advanceTimeBy(1_000)
            assertEquals(emptySet(), kept.keys.value)
            assertEquals(4, queued.size)
        }

    @Test
    fun theCarGetsTheLikedSongsAndThePlaylistsAsFoldersOfTracks() =
        runTest {
            // 300 entries in pages of 50, one of them no track: the car shows a hundred tracks, and three pages hold them.
            // A track Spotify no longer plays is one of them: the car plays it from YouTube Music like the others.
            val library =
                FakeLibrary(pageSize = 50).apply {
                    tracks = (1..300).map { if (it == 2) entry(null) else entry(track(it, playable = if (it == 4) false else null)) }
                }
            val fixture = Fixture(this, library)
            val auto = SpotifyInAuto(fixture.store, fixture.playback, fixture.connection)
            assertTrue(auto.available)

            // The playlist inside the folder is one the library also lists: shown once.
            val folders = auto.folders("Liked Songs")
            assertEquals(listOf("Liked Songs", "Delta", "alpha", "Charlie", "bravo", "Echo"), folders.map { it.title })
            assertTrue(folders.all { SpotifyInAuto.isList(it.mediaId) })
            val pagesForFolders = library.calls

            // In the order the user gave them: what they placed first, a playlist made since at the end.
            var order = listOf(folders[3].mediaId, "auto:spotify:playlist:deleted", folders[0].mediaId)
            val ordered = SpotifyInAuto(fixture.store, fixture.playback, fixture.connection) { order }
            assertEquals(listOf("Charlie", "Liked Songs", "Delta", "alpha", "bravo", "Echo"), ordered.folders("Liked Songs").map { it.title })
            // What the user orders is the library as it is.
            assertEquals(folders, ordered.libraryFolders("Liked Songs"))
            order = emptyList()
            assertEquals(folders, ordered.folders("Liked Songs"))
            assertEquals(pagesForFolders, library.calls)

            // A list is its tracks as Spotify has them: no more pages than it shows, and nothing asked of YouTube.
            val listed = auto.tracks(folders[1].mediaId).orEmpty()
            assertEquals(SpotifyInAuto.MAX_TRACKS, listed.size)
            assertEquals(pagesForFolders + 3, library.calls)
            assertEquals(listOf("Track 1", "Track 3", "Track 4"), listed.take(3).map { it.title })
            assertTrue(listed.all { it.id.startsWith(SpotifyInAuto.TRACK) })
            // Anything else in the car's tree is not Spotify's to answer for.
            assertNull(auto.tracks("auto:liked"))

            // A library that cannot be read gives no folders, and no account gives no Spotify folder at all.
            library.failAt = 0
            assertEquals(emptyList(), SpotifyInAuto(Fixture(this, library).store, fixture.playback, fixture.connection).folders("Liked Songs"))
            fixture.connection.state.value = Disconnected
            assertEquals(false, auto.available)
            fixture.scope.cancel()
        }

    @Test
    fun aTrackChosenInTheCarIsPlayedAsTheAppsOwnListPlaysIt() =
        runTest {
            val library = FakeLibrary(pageSize = 50).apply { tracks = (1..120).map { entry(track(it)) } }
            val fixture = Fixture(this, library)
            val auto = SpotifyInAuto(fixture.store, fixture.playback, fixture.connection)
            val list = "auto:spotify:playlist:p1"
            val listed = auto.tracks(list).orEmpty()

            // The list plays from the track chosen, with the tracks before it, and is fed with the pages after.
            assertTrue(auto.play(list, listed[4].id))
            assertEquals(100, fixture.playback.tracks.size)
            assertEquals(4, fixture.playback.startIndex)
            assertEquals("t5", fixture.playback.tracks[fixture.playback.startIndex].id)
            assertEquals((101..120).map { "t$it" }, fixture.playback.more?.invoke()?.map { it.id })
            assertNull(fixture.playback.more?.invoke())

            assertTrue(auto.addToQueue(list, listed[0].id))
            assertEquals(listOf("queue:t1"), fixture.playback.queued)

            // A song of the app's own, or a list that is not Spotify's, is left to the app.
            assertEquals(false, auto.play(list, "yt1"))
            assertEquals(false, auto.play("auto:liked", listed[0].id))
            assertEquals(false, auto.addToQueue("auto:liked", listed[0].id))
            fixture.scope.cancel()
        }
}
