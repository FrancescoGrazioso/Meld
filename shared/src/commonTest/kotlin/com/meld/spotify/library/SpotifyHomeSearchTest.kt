package com.meld.spotify.library

import com.metrolist.shared.model.SongItem
import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyBrowseCategory
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyConnection
import com.meld.spotify.SpotifyConnectionState
import com.meld.spotify.SpotifyConnectionState.Connected
import com.meld.spotify.SpotifyConnectionState.Disconnected
import com.meld.spotify.SpotifyConnectionState.Expired
import com.meld.spotify.SpotifyError
import com.meld.spotify.SpotifyHomeFeed
import com.meld.spotify.SpotifyHomeItem
import com.meld.spotify.SpotifyHomeSection
import com.meld.spotify.SpotifyPage
import com.meld.spotify.SpotifyPlaylist
import com.meld.spotify.SpotifySearchResult
import com.meld.spotify.SpotifyTrack
import com.meld.spotify.playback.SpotifyPlayback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class Session(
    initial: SpotifyConnectionState = Connected("Tester", null),
) : SpotifyConnection {
    override val state = MutableStateFlow(initial)

    override fun login(spDc: String) = Unit

    override fun logout() = Unit

    override fun refresh() = Unit
}

private fun album(id: String) =
    SpotifyAlbum(id, "spotify:album:$id", "Album $id", artists = listOf(SpotifyArtist("ar", "spotify:artist:ar", "Band")))

private fun playlistItem(id: String) =
    SpotifyHomeItem.Playlist(SpotifyPlaylist(id, "spotify:playlist:$id", "Playlist $id"), null, null, null)

private fun section(
    title: String?,
    vararg items: SpotifyHomeItem,
) = SpotifyHomeSection("spotify:section:$title", title, "HomeGenericSectionData", items.size, items.toList())

@OptIn(ExperimentalCoroutinesApi::class)
private class Home(
    test: TestScope,
    val session: Session,
    switchedOn: Boolean,
) {
    val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(test.testScheduler))
    val enabled = MutableStateFlow(switchedOn)
    var feed = SpotifyHomeFeed("Good afternoon", listOf(section("Mixes", playlistItem("p1"), playlistItem("p0"))))
    var failure: Exception? = null
    var releases: () -> List<SpotifyAlbum> = { emptyList() }
    var fromListening: suspend () -> List<SpotifyHomeShelf> = { emptyList() }
    var asked = 0
    var chips: () -> List<SpotifyBrowseCategory> = { emptyList() }
    var pages = mapOf<String, SpotifyHomeFeed>()
    val browsed = mutableListOf<String>()
    val order = MutableStateFlow(emptyList<String>())
    val off = MutableStateFlow(emptySet<String>())
    val home =
        SpotifyInHome(
            scope = scope,
            connection = session,
            enabled = enabled,
            home = {
                asked++
                failure?.let { throw it }
                feed
            },
            newReleases = { releases() },
            categories = { chips() },
            browse = { uri ->
                browsed += uri
                failure?.let { throw it }
                pages.getValue(uri)
            },
            fromListening = { fromListening() },
            order = order,
            off = off,
        )
    val state get() = home.state.value
    val titles get() = state.shelves.map { it.title }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyInHomeTest {
    private fun test(
        session: Session = Session(),
        enabled: Boolean = true,
        body: suspend Home.() -> Unit,
    ) = runTest(UnconfinedTestDispatcher()) {
        val fixture = Home(this, session, enabled)
        fixture.body()
        fixture.scope.cancel()
    }

    @Test
    fun theRowsOfTheHomeFeedAreShownInTheOrderTheUserGaveThem() =
        test(enabled = false) {
            val pop = SpotifyBrowseCategory("spotify:page:pop", "Pop")
            chips = { listOf(pop) }
            pages =
                mapOf(
                    pop.uri to
                        SpotifyHomeFeed(
                            "Pop",
                            listOf(section("Mixes", playlistItem("h1"), playlistItem("h2")), section("Pop hits", playlistItem("h3"), playlistItem("h4"))),
                        ),
                )
            feed =
                SpotifyHomeFeed(
                    "Good afternoon",
                    listOf(
                        section("Shortcuts", playlistItem("p1"), playlistItem("p0")),
                        section("Mixes", playlistItem("p2"), playlistItem("p3")),
                        section("Radio", playlistItem("p4"), playlistItem("p5")),
                    ),
                )
            releases = { listOf(album("a1")) }
            enabled.value = true
            val natural = listOf<String?>("Shortcuts", null, "Mixes", "Radio")
            assertEquals(natural, titles)
            // A row is known by its section, or by its key when Meld makes it: not by where it stands or what it is called.
            assertEquals(
                listOf("spotify:section:Shortcuts", SpotifyHomeShelf.NEW_RELEASES, "spotify:section:Mixes", "spotify:section:Radio"),
                state.shelves.map { it.orderName },
            )

            // The order applies at once, without asking Spotify again, and the first row is a row like the others.
            order.value = listOf("spotify:section:Radio", SpotifyHomeShelf.NEW_RELEASES, "spotify:section:Shortcuts")
            assertEquals(listOf<String?>("Radio", null, "Shortcuts", "Mixes"), titles)
            assertEquals(1, asked)
            assertEquals(listOf(false, false, true, false), state.shelves.map { it.compact })
            // What the user orders is the feed as it came.
            assertEquals(natural, home.feedRows.value.map { it.title })

            // The page of a category has rows of its own, in Spotify's order, whatever they are called.
            order.value = listOf("spotify:section:Radio", "spotify:section:Pop hits", "spotify:section:Mixes")
            home.select(pop)
            assertEquals(listOf<String?>("Mixes", "Pop hits"), titles)
            assertEquals(natural, home.feedRows.value.map { it.title })
            home.select(null)
            assertEquals(listOf<String?>("Radio", "Mixes", "Shortcuts", null), titles)

            // Reset: Spotify's own order again.
            order.value = emptyList()
            assertEquals(natural, titles)

            // A row that is turned off is not shown, and still listed to be turned on again; a category's page has all of its rows.
            off.value = setOf("spotify:section:Mixes", SpotifyHomeShelf.NEW_RELEASES)
            assertEquals(listOf<String?>("Shortcuts", "Radio"), titles)
            assertEquals(natural, home.feedRows.value.map { it.title })
            home.select(pop)
            assertEquals(listOf<String?>("Mixes", "Pop hits"), titles)
            home.select(null)
            // With every row off there is nothing of Spotify's to stand in for the usual home screen.
            off.value = home.feedRows.value.mapTo(hashSetOf()) { it.orderName }
            assertEquals(emptyList(), titles)
            assertFalse(state.replacesHome(wanted = true))
            off.value = emptySet()
            assertEquals(natural, titles)

            // Another account starts with nothing to order.
            session.state.value = Disconnected
            assertEquals(emptyList(), home.feedRows.value)
        }

    @Test
    fun theRowsMadeFromListeningComeAfterTheNewReleasesAndDoNotRepeatThem() =
        test(enabled = false) {
            feed = SpotifyHomeFeed("Good afternoon", listOf(section("Mixes", playlistItem("p1"), playlistItem("p0")), section("More", playlistItem("p2"), playlistItem("p3"))))
            releases = { listOf(album("a1")) }
            fromListening = {
                listOf(
                    SpotifyHomeShelf(SpotifyHomeShelf.LIKE_LISTENED, null, listOf(album("x1").toEntry(), album("x2").toEntry()), subject = "Band"),
                    SpotifyHomeShelf(SpotifyHomeShelf.NEW_FROM_LISTENED, null, listOf(album("a1").toEntry(), album("n1").toEntry(), album("n2").toEntry())),
                )
            }
            enabled.value = true
            assertEquals(listOf("0:spotify:section:Mixes", SpotifyHomeShelf.NEW_RELEASES, SpotifyHomeShelf.LIKE_LISTENED, SpotifyHomeShelf.NEW_FROM_LISTENED, "1:spotify:section:More"), state.shelves.map { it.key })
            assertEquals("Band", state.shelves[2].subject)
            // The album the followed artists' row has already is not shown twice.
            assertEquals(listOf("n1", "n2"), state.shelves[3].entries.map { it.id })

            // With one album left the row is not worth its place; a failure of theirs is not the feed's.
            fromListening = { listOf(SpotifyHomeShelf(SpotifyHomeShelf.NEW_FROM_LISTENED, null, listOf(album("a1").toEntry(), album("n1").toEntry()))) }
            home.refresh()
            assertEquals(3, state.shelves.size)
            assertNull(state.error)
        }

    @Test
    fun theHomeScreenDoesNotWaitForTheRowsMadeFromListening() =
        runTest {
            val fixture = Home(this, Session(), false)
            fixture.fromListening = {
                kotlinx.coroutines.delay(60_000)
                listOf(SpotifyHomeShelf(SpotifyHomeShelf.LIKE_LISTENED, null, listOf(album("x1").toEntry(), album("x2").toEntry()), subject = "Band"))
            }
            fixture.enabled.value = true
            testScheduler.advanceTimeBy(8_001)
            testScheduler.runCurrent()
            assertEquals(listOf<String?>("Mixes"), fixture.titles)
            fixture.scope.cancel()
        }

    @Test
    fun theFeedIsLoadedOnceAndKeptForTheSession() =
        test {
            assertEquals(listOf<String?>("Mixes"), titles)
            assertEquals(
                listOf("PLAYLIST:p1", "PLAYLIST:p0"),
                state.shelves
                    .single()
                    .entries
                    .map { it.key },
            )
            assertNull(state.error)

            // Switching it off hides the rows; switching it back on shows what was loaded, without asking again.
            enabled.value = false
            assertTrue(state.shelves.isEmpty())
            enabled.value = true
            assertEquals(listOf<String?>("Mixes"), titles)
            assertEquals(1, asked)
        }

    @Test
    fun switchedOffNothingIsAskedUntilItIsSwitchedOn() =
        test(enabled = false) {
            assertEquals(0, asked)
            assertTrue(state.shelves.isEmpty())
            enabled.value = true
            assertEquals(listOf<String?>("Mixes"), titles)
        }

    @Test
    fun aSectionWithoutATitleTakesTheGreetingAndARepeatedItemIsShownOnce() =
        test {
            feed = SpotifyHomeFeed("Good evening", listOf(section(null, playlistItem("p1"), playlistItem("p1"), playlistItem("p2"))))
            home.refresh()
            assertEquals(listOf<String?>("Good evening"), titles)
            assertEquals(
                listOf("PLAYLIST:p1", "PLAYLIST:p2"),
                state.shelves
                    .single()
                    .entries
                    .map { it.key },
            )
        }

    @Test
    fun refreshAsksAgainAndAFailureKeepsWhatWasShown() =
        test {
            feed = SpotifyHomeFeed(null, listOf(section("Fresh", playlistItem("p2"), playlistItem("p3"))))
            home.refresh()
            assertEquals(listOf<String?>("Fresh"), titles)
            assertEquals(2, asked)

            failure = SpotifyError.Offline(RuntimeException())
            home.refresh()
            assertEquals(listOf<String?>("Fresh"), titles)
            assertIs<SpotifyError.Offline>(state.error)

            failure = null
            home.refresh()
            assertNull(state.error)
            assertEquals(4, asked)
        }

    @Test
    fun aFailedFirstLoadLeavesOnlyTheErrorAndCanBeRetried() =
        test(enabled = false) {
            failure = IllegalStateException("not a Spotify error")
            enabled.value = true
            assertTrue(state.shelves.isEmpty())
            assertIs<SpotifyError.Changed>(state.error)

            failure = null
            home.refresh()
            assertEquals(listOf<String?>("Mixes"), titles)
            assertNull(state.error)
        }

    @Test
    fun anExpiredSessionDropsTheFeedAndASignInLoadsItAgain() =
        test {
            session.state.value = Expired("Tester")
            assertTrue(state.expired)
            assertTrue(state.shelves.isEmpty())

            session.state.value = Connected("Tester", null)
            assertEquals(false, state.expired)
            assertEquals(listOf<String?>("Mixes"), titles)
            assertEquals(2, asked)
        }

    @Test
    fun anExpiredSessionIsNotMentionedWhenSpotifyIsSwitchedOff() =
        test(Session(Expired("Tester")), enabled = false) {
            assertEquals(false, state.expired)
            assertEquals(0, asked)
        }

    @Test
    fun withoutAnAccountNothingIsAskedAndConnectingLoadsTheFeed() =
        test(Session(Disconnected)) {
            assertEquals(0, asked)
            assertTrue(state.shelves.isEmpty())
            assertEquals(false, state.expired)
            session.state.value = Connected("Tester", null)
            assertEquals(listOf<String?>("Mixes"), titles)
        }

    @Test
    fun newReleasesAreARowOfTheirOwnAndTheFeedIsShownWithoutThemWhenTheyFail() =
        test {
            releases = { listOf(album("a1"), album("a1"), album("a2")) }
            home.refresh()
            val shelf = state.shelves.last()
            assertEquals(SpotifyHomeShelf.NEW_RELEASES, shelf.key)
            assertEquals(listOf("ALBUM:a1", "ALBUM:a2"), shelf.entries.map { it.key })

            releases = { throw SpotifyError.Unavailable(503) }
            home.refresh()
            assertEquals(listOf<String?>("Mixes"), titles)
            assertNull(state.error)
        }

    @Test
    fun rowsSentInPiecesArePutTogetherAndTheCardsLeftAloneMakeOneRow() =
        test {
            feed =
                SpotifyHomeFeed(
                    "Good evening",
                    listOf(
                        // Spotify's shortcuts: no title of their own, shown as a grid whatever their number.
                        section(null, playlistItem("s1")),
                        section("More like X", playlistItem("m1")),
                        section("New release from Y", playlistItem("n1")),
                        section("More like X", playlistItem("m2"), playlistItem("m1")),
                        section("For fans of Z", playlistItem("f1")),
                        // Alone, and already a card of a row above: not shown twice.
                        section("Again", playlistItem("m2")),
                    ),
                )
            releases = { listOf(album("a1")) }
            home.refresh()
            assertEquals(listOf("Good evening", null, "More like X", null), titles)
            assertEquals(listOf(true, false, false, false), state.shelves.map { it.compact })
            // The new releases come right under the first row, not at the end.
            assertEquals(SpotifyHomeShelf.NEW_RELEASES, state.shelves[1].key)
            assertEquals(listOf("PLAYLIST:m1", "PLAYLIST:m2"), state.shelves[2].entries.map { it.key })
            // The rows that had one card each end as one row; a lone such card would have none.
            assertEquals(SpotifyHomeShelf.MORE, state.shelves[3].key)
            assertEquals(listOf("PLAYLIST:n1", "PLAYLIST:f1"), state.shelves[3].entries.map { it.key })

            feed = feed.copy(sections = feed.sections.dropLast(2))
            home.refresh()
            assertEquals(listOf("Good evening", null, "More like X"), titles)
        }

    @Test
    fun aCategoryOfMusicShowsItsPageInPlaceOfTheFeedAndGivesItBack() =
        test(enabled = false) {
            val pop = SpotifyBrowseCategory("spotify:page:pop", "Pop")
            val rock = SpotifyBrowseCategory("spotify:page:rock", "Rock")
            chips = { listOf(pop, rock) }
            pages =
                mapOf(
                    pop.uri to SpotifyHomeFeed("Pop", listOf(section("Pop hits", playlistItem("h1"), playlistItem("h2")))),
                    rock.uri to SpotifyHomeFeed("Rock", emptyList()),
                )
            enabled.value = true
            assertEquals(listOf(pop, rock), state.categories)
            assertNull(state.selected)
            assertEquals(listOf<String?>("Mixes"), titles)

            home.select(pop)
            assertEquals(pop, state.selected)
            assertEquals(listOf<String?>("Pop hits"), titles)
            assertEquals(listOf(pop.uri), browsed)

            // A page with nothing to show is an error, and the rows stay: every chip is music, none is taken away.
            home.select(rock)
            assertIs<SpotifyError.Changed>(state.error)
            assertEquals(listOf<String?>("Pop hits"), titles)
            assertEquals(listOf(pop, rock), state.categories)
            assertTrue(state.replacesHome(wanted = true))

            // Picking nothing is the home feed again, without asking for the chips a second time.
            home.select(null)
            assertNull(state.selected)
            assertNull(state.error)
            assertEquals(listOf<String?>("Mixes"), titles)
        }

    @Test
    fun theFeedIsShownWithoutChipsWhenTheyCannotBeRead() =
        test(enabled = false) {
            chips = { throw SpotifyError.Unavailable(503) }
            enabled.value = true
            assertEquals(listOf<String?>("Mixes"), titles)
            assertTrue(state.categories.isEmpty())
            assertNull(state.error)
        }

    @Test
    fun spotifyStandsInForTheHomeOnlyWhileItHasSomethingToShowOrIsAwaited() =
        test(enabled = false) {
            // Not wanted, or Spotify switched off on the home screen: the usual home.
            assertFalse(state.replacesHome(wanted = true))
            failure = SpotifyError.Offline(RuntimeException("no route to host"))
            enabled.value = true
            // The first answer failed: nothing of Spotify to show, so nothing is held back.
            assertFalse(state.replacesHome(wanted = true))

            failure = null
            home.refresh()
            assertTrue(state.replacesHome(wanted = true))
            assertFalse(state.replacesHome(wanted = false))

            // A refresh that fails keeps the rows, and the home stays Spotify's.
            failure = SpotifyError.Offline(RuntimeException("no route to host"))
            home.refresh()
            assertIs<SpotifyError.Offline>(state.error)
            assertTrue(state.replacesHome(wanted = true))

            session.state.value = Expired("Tester")
            assertFalse(state.replacesHome(wanted = true))
        }

    @Test
    fun anEmptyFeedLeavesTheUsualHomeAndAFeedOnItsWayHoldsItBack() =
        test(enabled = false) {
            // Connected and switched on, the answer not in yet.
            assertTrue(SpotifyInHomeState(Connected("Tester", null)).replacesHome(wanted = true))

            feed = SpotifyHomeFeed("Good afternoon", emptyList())
            enabled.value = true
            assertTrue(state.loaded)
            assertTrue(state.shelves.isEmpty())
            assertFalse(state.replacesHome(wanted = true))
        }

    @Test
    fun onlyTheUsersOwnRowsStayOnASpotifyOnlyHome() {
        val kept = listOf("speed_dial", "keep_listening", "forgotten_favorites")
        val dropped = listOf("chip_0_3", "quick_picks", "new_releases", "trending", "album_charts", "similar_UC1_0", "community_playlists", "recap_playlists", "podcasts", "moods", "section_FEmusic_x_2")
        assertEquals(kept, (kept + dropped).filter(::staysOnSpotifyOnlyHome))
    }
}

private fun song(
    id: String,
    playable: Boolean? = null,
) = SpotifyTrack(id, "spotify:track:$id", "Track $id", emptyList(), null, 1000, false, playable = playable)

private class Player : SpotifyPlayback {
    val calls = mutableListOf<String>()

    override fun play(
        tracks: List<SpotifyTrack>,
        startIndex: Int,
        title: String?,
        shuffle: Boolean,
        then: List<SongItem>,
        source: String?,
        more: (suspend () -> List<SpotifyTrack>?)?,
    ) {
        calls += "play:${tracks.joinToString(",") { it.id }}@$startIndex:$title"
    }

    override fun playNext(tracks: List<SpotifyTrack>) {
        calls += "next:${tracks.joinToString(",") { it.id }}"
    }

    override fun addToQueue(tracks: List<SpotifyTrack>) {
        calls += "queue:${tracks.joinToString(",") { it.id }}"
    }
}

private const val PAGE = 2
private const val TRACK_TOTAL = 5

@OptIn(ExperimentalCoroutinesApi::class)
private class Search(
    test: TestScope,
    val session: Session,
) {
    val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(test.testScheduler))
    val asked = mutableListOf<String>()
    val held = mutableMapOf<String, CompletableDeferred<Unit>>()
    var failure: Exception? = null
    val player = Player()

    /** Five tracks in pages of two; one result of every other kind, all on the first page. */
    val search =
        SpotifyInSearch(scope, session, { query, offset ->
            asked += "$query@$offset"
            held[query]?.await()
            failure?.let { throw it }
            val tracks = (offset until minOf(offset + PAGE, TRACK_TOTAL)).map { song("$query$it") }
            val first = offset == 0

            fun <T> one(item: T) = SpotifyPage(listOfNotNull(item.takeIf { first }), 1, null)
            SpotifySearchResult(
                tracks = SpotifyPage(tracks, TRACK_TOTAL, (offset + PAGE).takeIf { it < TRACK_TOTAL }),
                albums = one(album("al")),
                artists = one(SpotifyArtist("ar", "spotify:artist:ar", "Band")),
                playlists = one(SpotifyPlaylist("pl", "spotify:playlist:pl", "Mix", ownerName = "Owner", trackCount = 3)),
            )
        }, player)
    val state get() = search.state.value
    val trackIds get() = state.tracks.map { it.id }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyInSearchTest {
    private fun test(
        session: Session = Session(),
        body: suspend Search.() -> Unit,
    ) = runTest(UnconfinedTestDispatcher()) {
        val fixture = Search(this, session)
        fixture.body()
        fixture.scope.cancel()
    }

    @Test
    fun anEmptyQueryAsksNothingAndClearsTheResults() =
        test {
            search.search("")
            search.search("   ")
            assertTrue(asked.isEmpty())

            search.search("daft")
            search.search("")
            assertTrue(state.isEmpty)
            assertEquals("", state.query)
            assertEquals(listOf("daft@0"), asked)
        }

    @Test
    fun resultsAreMappedPerKind() =
        test {
            search.search(" daft ")
            assertEquals("daft", state.query)
            assertEquals(false, state.searching)
            assertEquals(listOf("daft0", "daft1"), trackIds)
            assertEquals(listOf(SpotifyLibraryEntry(SpotifyLibraryEntryKind.ARTIST, "ar", "Band")), state.artists)
            assertEquals(listOf(SpotifyLibraryEntry(SpotifyLibraryEntryKind.ALBUM, "al", "Album al", detail = "Band")), state.albums)
            assertEquals(
                listOf(SpotifyLibraryEntry(SpotifyLibraryEntryKind.PLAYLIST, "pl", "Mix", detail = "Owner", count = 3)),
                state.entries(SpotifySearchKind.PLAYLISTS),
            )
            assertEquals(mapOf(SpotifySearchKind.TRACKS to 2), state.next)
        }

    @Test
    fun theQueryAlreadyShownIsNotAskedAgain() =
        test {
            search.search("daft")
            search.search("daft")
            assertEquals(listOf("daft@0"), asked)
        }

    @Test
    fun aNewerQueryCancelsTheOneUnderWay() =
        test {
            val slow = CompletableDeferred<Unit>()
            held["slow"] = slow
            search.search("slow")
            assertTrue(state.searching)

            search.search("fast")
            slow.complete(Unit)
            assertEquals("fast", state.query)
            assertEquals(listOf("fast0", "fast1"), trackIds)
            assertEquals(listOf("slow@0", "fast@0"), asked)
        }

    @Test
    fun moreOfAKindIsLoadedPageByPageUntilSpotifyHasNoMore() =
        test {
            search.search("daft")
            search.loadMore(SpotifySearchKind.TRACKS)
            assertEquals(listOf("daft0", "daft1", "daft2", "daft3"), trackIds)
            search.loadMore(SpotifySearchKind.TRACKS)
            assertEquals(5, state.tracks.size)
            assertTrue(state.next.isEmpty())
            // The other kinds came with the first answer and are not doubled by a page of tracks.
            assertEquals(1, state.albums.size)

            search.loadMore(SpotifySearchKind.TRACKS)
            search.loadMore(SpotifySearchKind.ALBUMS)
            assertEquals(listOf("daft@0", "daft@2", "daft@4"), asked)
        }

    @Test
    fun aFailedSearchCarriesTheSpotifyErrorAndIsRetried() =
        test {
            failure = SpotifyError.RateLimited(30)
            search.search("daft")
            assertIs<SpotifyError.RateLimited>(state.error)
            assertEquals(false, state.searching)
            assertTrue(state.isEmpty)

            failure = IllegalStateException("not a Spotify error")
            search.retry(null)
            assertIs<SpotifyError.Changed>(state.error)

            failure = null
            search.retry(null)
            assertNull(state.error)
            assertEquals(listOf("daft0", "daft1"), trackIds)
        }

    @Test
    fun aFailedPageKeepsTheResultsAndIsRetried() =
        test {
            search.search("daft")
            failure = SpotifyError.Offline(RuntimeException())
            search.loadMore(SpotifySearchKind.TRACKS)
            assertIs<SpotifyError.Offline>(state.error)
            assertEquals(false, state.loadingMore)
            assertEquals(listOf("daft0", "daft1"), trackIds)
            // Nothing more is asked while the failure is shown.
            search.loadMore(SpotifySearchKind.TRACKS)
            assertEquals(listOf("daft@0", "daft@2"), asked)

            failure = null
            search.retry(SpotifySearchKind.TRACKS)
            assertNull(state.error)
            assertEquals(4, state.tracks.size)
        }

    @Test
    fun withoutAConnectedAccountNothingIsAsked() =
        test(Session(Expired("Tester"))) {
            search.search("daft")
            assertTrue(asked.isEmpty())
            assertTrue(state.isEmpty)
        }

    @Test
    fun aTrackPlaysFollowedByTheRestOfTheListedTracks() =
        test {
            search.search("daft")
            val listed = listOf(song("a"), song("gone", playable = false), song("b"), song("c"))
            search.play(listed, 2)
            // A track Spotify no longer plays is played like the others: the song comes from YouTube Music.
            search.play(listed, 1)
            search.playNext(listed[0])
            search.addToQueue(listed[3])
            assertEquals(listOf("play:a,gone,b,c@2:daft", "play:a,gone,b,c@1:daft", "next:a", "queue:c"), player.calls)
        }
}
