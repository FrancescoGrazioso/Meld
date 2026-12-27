package com.meld.spotify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun spotifyFixture(name: String): String =
    checkNotNull(SpotifyParsersTest::class.java.getResourceAsStream("/spotify/$name")).bufferedReader().use { it.readText() }

private fun data(json: String): JsonObject =
    Json
        .parseToJsonElement(json)
        .jsonObject
        .getValue("data")
        .jsonObject

class SpotifyParsersTest {
    @Test
    fun homeSampleCapturedFromTheWebPlayer() {
        val feed = assertNotNull(parseHome(data(spotifyFixture("home.json")), emptyList()))
        assertEquals("Good afternoon", feed.greeting)
        // The episodes-only section has nothing this client can show and is left out.
        assertEquals(listOf(null, "Made For Test User", "Recommended for today", "Your favorite artists"), feed.sections.map { it.title })

        val shorts = feed.sections.first()
        assertEquals("HomeShortsSectionData", shorts.typename)
        assertEquals("spotify:section:0JQ5DAIiKWzVFULQfUm85Y", shorts.uri)
        assertEquals(48, shorts.totalCount)
        assertEquals(9, shorts.items.size)

        val mix = assertIs<SpotifyHomeItem.Playlist>(shorts.items.first())
        assertEquals("id00000000000000000007", mix.playlist.id)
        assertEquals("Name 1", mix.playlist.name)
        assertEquals("Spotify", mix.playlist.ownerName)
        assertEquals("spotify", mix.playlist.ownerId)
        assertEquals(50, mix.playlist.trackCount)
        assertTrue(
            mix.playlist.images
                .single()
                .url
                .startsWith("https://pickasso.spotifycdn.com/"),
        )
        assertEquals("topic-mix", mix.format)
        assertEquals("#6F6FC0", mix.colorHex)
        assertEquals("Test User", mix.madeFor)

        val album =
            shorts.items
                .filterIsInstance<SpotifyHomeItem.Album>()
                .first()
                .album
        assertEquals("spotify:album:id00000000000000000020", album.uri)
        assertEquals("Name 9", album.name)
        assertEquals("single", album.type)
        assertEquals(listOf("Name 6", "Name 7", "Name 8"), album.artists.map { it.name })
        assertEquals(3, album.images.size)

        val artist =
            shorts.items
                .filterIsInstance<SpotifyHomeItem.Artist>()
                .first()
                .artist
        assertEquals("id00000000000000000014", artist.id)
        assertEquals("Name 3", artist.name)
        assertEquals(640, artist.images.first().width)
    }

    @Test
    fun playlistKeepsEveryEntryAndOnlyRealTracksBecomeTracks() {
        val page = assertNotNull(parsePlaylistPage(data(spotifyFixture("playlist.json")), "spotify:playlist:p1", 0, 100))
        assertEquals(
            SpotifyPlaylist("p1", "spotify:playlist:p1", "Road trip", "Songs for the car", page.playlist.images, "owner1", "Owner", 7),
            page.playlist,
        )
        assertEquals(
            "https://i.scdn.co/image/playlist-cover",
            page.playlist.images
                .single()
                .url,
        )

        // Seven raw entries, one of them null: paging follows Spotify's count, not ours.
        assertEquals(7, page.tracks.total)
        assertNull(page.tracks.nextOffset)
        assertEquals(listOf("u1", "u2", "u3", "u4", "u6", "u7"), page.tracks.items.map { it.uid })
        assertEquals(listOf("t1", "t2", null, null, null, null), page.tracks.items.map { it.track?.id })
        assertEquals("spotify:episode:e1", page.tracks.items[2].uri)
        assertEquals("spotify:local:Artist:Album:Title:200", page.tracks.items[3].uri)

        val first = assertNotNull(page.tracks.items[0].track)
        assertEquals("spotify:track:t1", first.uri)
        assertEquals("Song One", first.name)
        assertEquals(listOf("a1" to "Artist A", "a2" to "Artist B"), first.artists.map { it.id to it.name })
        assertEquals("al1", first.album?.id)
        assertEquals("Album One", first.album?.name)
        assertEquals(
            "https://i.scdn.co/image/al1",
            first.album
                ?.images
                ?.single()
                ?.url,
        )
        assertEquals(201_000, first.durationMs)
        assertTrue(first.explicit)
        assertEquals(true, first.playable)
        assertNull(first.isrc)
        assertEquals("2026-01-02T03:04:05Z", page.tracks.items[0].addedAt)

        val second = assertNotNull(page.tracks.items[1].track)
        assertEquals("spotify:track:t2", second.uri)
        assertEquals(180_500, second.durationMs)
        assertEquals(false, second.explicit)
        assertEquals(listOf("Artist A"), second.artists.map { it.name })
    }

    @Test
    fun likedSongsPageContinuesWhileSpotifyReportsMore() {
        val page = assertNotNull(parseLikedSongs(data(spotifyFixture("liked-songs.json")), 50, 2))
        assertEquals(120, page.total)
        assertEquals(52, page.nextOffset)
        assertEquals(listOf("l1", "l2"), page.items.map { it.track?.id })
        assertEquals("2026-05-06T07:08:09Z", page.items[0].addedAt)
        val track = assertNotNull(page.items[0].track)
        assertEquals("Liked One", track.name)
        assertEquals("Album Nine", track.album?.name)
        assertEquals(222_000, track.durationMs)
        assertTrue(track.explicit)
    }

    @Test
    fun albumTracksCarryTheAlbum() {
        val (album, tracks) = assertNotNull(parseAlbumPage(data(spotifyFixture("album.json")), "spotify:album:al1", 0, 50))
        assertEquals("Album One", album.name)
        assertEquals("album", album.type)
        assertEquals("2024-03-01T00:00:00Z", album.releaseDate)
        assertEquals(2, album.totalTracks)
        assertEquals(listOf("Artist A"), album.artists.map { it.name })
        assertEquals(2, album.images.size)
        assertNull(tracks.nextOffset)
        assertEquals(listOf("t1", "t2"), tracks.items.map { it.id })
        assertEquals(listOf(album, album), tracks.items.map { it.album })
        assertEquals(listOf(true, false), tracks.items.map { it.explicit })
        assertEquals(listOf("Artist A", "Artist B"), tracks.items[1].artists.map { it.name })
    }

    @Test
    fun pageEndsOnSpotifysTotalOrOnAnEmptyResponse() {
        assertEquals(3, page(listOf("a"), rawCount = 3, total = 10, offset = 0, limit = 3).nextOffset)
        assertNull(page(listOf("a"), rawCount = 3, total = 3, offset = 0, limit = 3).nextOffset)
        assertNull(page(emptyList<String>(), rawCount = 0, total = 10, offset = 4, limit = 3).nextOffset)
        // Without a total, a full raw page means there may be more.
        assertEquals(6, page(emptyList<String>(), rawCount = 3, total = null, offset = 3, limit = 3).nextOffset)
        assertNull(page(listOf("a"), rawCount = 2, total = null, offset = 3, limit = 3).nextOffset)
    }

    @Test
    fun libraryNodeKeepsFoldersAndCollaborativePlaylists() {
        val json =
            """
            {"data":{"me":{"libraryV3":{"totalCount":60,"pagingInfo":{"limit":4,"offset":0},"items":[
              {"item":{"__typename":"LibraryPseudoPlaylistResponseWrapper","_uri":"spotify:collection:tracks","data":{"__typename":"PseudoPlaylist","name":"Liked Songs"}}},
              {"item":{"__typename":"FolderResponseWrapper","_uri":"spotify:user:u1:folder:f1","data":{"__typename":"Folder","name":"Rock","totalLength":3}}},
              {"item":{"__typename":"CollaborativePlaylistResponseWrapper","_uri":"spotify:playlist:p2","data":{"__typename":"Playlist","name":"Shared","description":"","images":{"items":[]},"ownerV2":{"data":{"name":"Friend","uri":"spotify:user:friend"}}}}},
              {"item":{"__typename":"NotFound"}}
            ]}}}}
            """.trimIndent()
        val node = assertNotNull(parseLibraryNode(data(json), 0, 4))
        assertEquals(4, node.nextOffset)
        assertEquals(60, node.total)
        assertEquals(SpotifyFolder("spotify:user:u1:folder:f1", "Rock", 3), assertIs<SpotifyLibraryItem.Folder>(node.items[0]).folder)
        val playlist = assertIs<SpotifyLibraryItem.Playlist>(node.items[1]).playlist
        assertEquals(listOf("p2", "Shared", "friend", "Friend"), listOf(playlist.id, playlist.name, playlist.ownerId, playlist.ownerName))
    }

    /** What the library sorts by: an entry of the library says when it was added and when it was last played. */
    @Test
    fun libraryEntriesSayWhenTheyWereAddedAndPlayed() {
        val json =
            """
            {"data":{"me":{"libraryV3":{"totalCount":4,"items":[
              {"addedAt":{"isoString":"2026-12-01T10:00:00Z"},"playedAt":{"isoString":"2026-12-20T08:30:00Z"},"item":{"__typename":"PlaylistResponseWrapper","_uri":"spotify:playlist:p1","data":{"__typename":"Playlist","name":"Dated"}}},
              {"addedAt":{"isoString":"2026-11-01T00:00:00Z"},"playedAt":null,"item":{"__typename":"FolderResponseWrapper","_uri":"spotify:user:u1:folder:f1","data":{"__typename":"Folder","name":"Rock"}}},
              {"addedAt":{"isoString":"not a date"},"item":{"__typename":"PlaylistResponseWrapper","_uri":"spotify:playlist:p2","data":{"__typename":"Playlist","name":"Undated"}}},
              {"addedAt":{"isoString":"2026-10-01T00:00:00Z"},"item":{"__typename":"ArtistResponseWrapper","_uri":"spotify:artist:a1","data":{"__typename":"Artist","profile":{"name":"Artist A"}}}},
              {"addedAt":{"isoString":"2026-09-01T00:00:00Z"},"item":{"__typename":"AlbumResponseWrapper","_uri":"spotify:album:al1","data":{"__typename":"Album","name":"Album One"}}}
            ]}}}}
            """.trimIndent()
        val node = assertNotNull(parseLibraryNode(data(json), 0, 50)).items
        val dated = assertIs<SpotifyLibraryItem.Playlist>(node[0]).playlist
        assertEquals(SpotifyLibraryDates(addedAt = 1796119200000, playedAt = 1797755400000), dated.library)
        assertEquals(SpotifyLibraryDates(addedAt = 1793491200000, playedAt = null), assertIs<SpotifyLibraryItem.Folder>(node[1]).folder.library)
        assertNull(assertIs<SpotifyLibraryItem.Playlist>(node[2]).playlist.library)
        assertEquals(1790812800000, assertNotNull(parseLibraryArtists(data(json), 0, 50)).items.single().library?.addedAt)
        assertEquals(1788220800000, assertNotNull(parseLibraryAlbums(data(json), 0, 50)).items.single().library?.addedAt)
    }

    @Test
    fun libraryArtistsAndAlbums() {
        val json =
            """
            {"data":{"me":{"libraryV3":{"totalCount":2,"items":[
              {"item":{"__typename":"ArtistResponseWrapper","_uri":"spotify:artist:a1","data":{"__typename":"Artist","profile":{"name":"Artist A"},"visuals":{"avatarImage":{"sources":[{"url":"https://i.scdn.co/image/a1","width":160,"height":160}]}}}}},
              {"item":{"__typename":"AlbumResponseWrapper","_uri":"spotify:album:al1","data":{"__typename":"Album","name":"Album One","artists":{"items":[{"uri":"spotify:artist:a1","profile":{"name":"Artist A"}}]},"coverArt":{"sources":[{"url":"https://i.scdn.co/image/al1"}]}}}}
            ]}}}}
            """.trimIndent()
        val artists = assertNotNull(parseLibraryArtists(data(json), 0, 50))
        assertEquals(
            listOf(SpotifyArtist("a1", "spotify:artist:a1", "Artist A", listOf(SpotifyImage("https://i.scdn.co/image/a1", 160, 160)))),
            artists.items,
        )
        assertNull(artists.nextOffset)
        val albums = assertNotNull(parseLibraryAlbums(data(json), 0, 50))
        assertEquals(listOf("al1" to "Album One"), albums.items.map { it.id to it.name })
    }

    @Test
    fun searchChecksTypenamesAndPagesEachSectionOnItsOwnTotal() {
        val json =
            """
            {"data":{"searchV2":{
              "tracksV2":{"totalCount":40,"items":[
                {"item":{"__typename":"TrackResponseWrapper","data":{"__typename":"Track","uri":"spotify:track:t1","name":"Song One","artists":{"items":[{"uri":"spotify:artist:a1","profile":{"name":"Artist A"}}]},"albumOfTrack":{"uri":"spotify:album:al1","name":"Album One"},"duration":{"totalMilliseconds":1000}}}},
                {"item":{"__typename":"EpisodeOrChapterResponseWrapper","data":{"__typename":"Episode","uri":"spotify:episode:e1","name":"Episode"}}}
              ]},
              "albumsV2":{"totalCount":1,"items":[{"__typename":"AlbumResponseWrapper","data":{"__typename":"Album","uri":"spotify:album:al1","name":"Album One","type":"SINGLE","date":{"year":2020},"artists":{"items":[{"uri":"spotify:artist:a1","profile":{"name":"Artist A"}}]}}}]},
              "artists":{"totalCount":1,"items":[{"__typename":"ArtistResponseWrapper","data":{"__typename":"Artist","uri":"spotify:artist:a1","profile":{"name":"Artist A"}}}]},
              "playlists":{"totalCount":1,"items":[{"__typename":"PlaylistResponseWrapper","data":{"__typename":"Playlist","uri":"spotify:playlist:p1","name":"Road trip","ownerV2":{"data":{"name":"Owner","uri":"spotify:user:owner1"}}}}]}
            }}}
            """.trimIndent()
        val result = assertNotNull(parseSearch(data(json), 0, 2))
        assertEquals(listOf("t1"), result.tracks.items.map { it.id })
        assertEquals(2, result.tracks.nextOffset)
        assertEquals(listOf("single" to "2020"), result.albums.items.map { it.type to it.releaseDate })
        assertNull(result.albums.nextOffset)
        assertEquals(listOf("Artist A"), result.artists.items.map { it.name })
        assertEquals(listOf("owner1"), result.playlists.items.map { it.ownerId })
    }

    @Test
    fun artistOverviewAndNewReleases() {
        val artistJson =
            """
            {"data":{"artistUnion":{"profile":{"name":"Artist A"},"visuals":{"avatarImage":{"sources":[{"url":"https://i.scdn.co/image/a1"}]}},
              "discography":{"topTracks":{"items":[{"track":{"uri":"spotify:track:t1","name":"Song One","artists":{"items":[{"uri":"spotify:artist:a1","profile":{"name":"Artist A"}}]},"albumOfTrack":{"uri":"spotify:album:al1","name":"Album One"},"duration":{"totalMilliseconds":1000}}},{"track":null}]},
                "albums":{"items":[{"releases":{"items":[{"uri":"spotify:album:al1","name":"Album One","date":{"year":2020}}]}},{"releases":{"items":[{"name":"No uri"}]}}]}},
              "relatedContent":{"relatedArtists":{"items":[{"uri":"spotify:artist:a2","profile":{"name":"Artist B"}},{"uri":"spotify:artist:a3"}]}}}}}
            """.trimIndent()
        val overview = assertNotNull(parseArtistOverview(data(artistJson), "spotify:artist:a1"))
        assertEquals("Artist A", overview.artist.name)
        assertEquals(listOf("t1"), overview.topTracks.map { it.id })
        assertEquals(listOf("a2"), overview.relatedArtists.map { it.id })
        assertEquals(listOf("al1" to "2020"), overview.albums.map { it.id to it.releaseDate })

        val feedJson =
            """
            {"data":{"whatsNewFeedItems":{"totalCount":5,"items":[
              {"content":{"__typename":"AlbumResponseWrapper","data":{"__typename":"Album","uri":"spotify:album:al1","name":"Album One","albumType":"EP","date":{"isoString":"2026-11-01T00:00:00Z"},"artists":{"items":[{"uri":"spotify:artist:a1","profile":{"name":"Artist A"}}]}}}},
              {"content":{"__typename":"EpisodeOrChapterResponseWrapper","data":{"__typename":"Episode","uri":"spotify:episode:e1"}}}
            ]}}}
            """.trimIndent()
        val releases = assertNotNull(parseNewReleases(data(feedJson), 0, 2))
        assertEquals(listOf("ep" to "2026-11-01T00:00:00Z"), releases.items.map { it.type to it.releaseDate })
        assertEquals(2, releases.nextOffset)
    }

    // The shape is the one Spotify answered with on 26 December 2026, as the MeldSpotifyShape log showed it.
    @Test
    fun anArtistsPageHasEveryShelfSpotifyShows() {
        val json =
            """
            {"data":{"artistUnion":{"__typename":"Artist","id":"a1","uri":"spotify:artist:a1",
              "profile":{"name":"Artist A",
                "biography":{"text":"Formed in <a href=\"spotify:artist:a9\">Agoura Hills</a> &amp; still touring.<br>Second line.","type":"AUTOBIOGRAPHY"},
                "playlistsV2":{"totalCount":1,"items":[{"data":{"__typename":"Playlist","uri":"spotify:playlist:p1","name":"Artist A picks","description":"","images":{"items":[{"sources":[{"url":"https://i.scdn.co/image/p1"}]}]},"ownerV2":{"data":{"__typename":"User","name":"Artist A"}}}}]}},
              "discography":{
                "topTracks":{"items":[]},
                "albums":{"totalCount":1,"items":[{"releases":{"items":[{"id":"al1","uri":"spotify:album:al1","name":"Album One","type":"ALBUM","date":{"year":2020},"coverArt":{"sources":[{"url":"https://i.scdn.co/image/al1","width":300,"height":300}]}}]}}]},
                "singles":{"totalCount":3,"items":[
                  {"releases":{"items":[{"id":"s1","uri":"spotify:album:s1","name":"Single One","type":"SINGLE","date":{"year":2024}}]}},
                  {"releases":{"items":[{"id":"e1","uri":"spotify:album:e1","name":"Short Play","type":"EP","date":{"year":2023}}]}},
                  {"releases":{"items":[{"id":"al1","uri":"spotify:album:al1","name":"Album One","type":"ALBUM","date":{"year":2020}}]}}]},
                "compilations":{"totalCount":1,"items":[{"releases":{"items":[{"id":"c1","uri":"spotify:album:c1","name":"Best Of","type":"COMPILATION","date":{"year":2019}}]}}]},
                "popularReleasesAlbums":{"totalCount":1,"items":[{"id":"s1","uri":"spotify:album:s1","name":"Single One","type":"SINGLE"}]}},
              "relatedContent":{
                "appearsOn":{"totalCount":1,"items":[{"releases":{"totalCount":1,"items":[{"id":"x1","uri":"spotify:album:x1","name":"Soundtrack","type":"COMPILATION","date":{"year":2007},"artists":{"items":[{"uri":"spotify:artist:a0","profile":{"name":"Various Artists"}}]}}]}}]},
                "featuringV2":{"totalCount":2,"items":[
                  {"data":{"__typename":"Playlist","id":"p2","uri":"spotify:playlist:p2","name":"This Is Artist A","description":"The essential tracks, <a href=\"spotify:genre:rock\">all in one playlist</a>.","images":{"totalCount":1,"items":[{"sources":[{"url":"https://i.scdn.co/image/p2"}]}]},"ownerV2":{"data":{"__typename":"User","name":"Spotify"}}}},
                  {"data":{"__typename":"NotFound"}}]},
                "discoveredOnV2":{"totalCount":3,"items":[
                  {"data":{"__typename":"GenericError"}},
                  {"data":{"__typename":"Playlist","id":"p3","uri":"spotify:playlist:p3","name":"Rock Classics","description":"","images":{"totalCount":0,"items":[]},"ownerV2":{"data":{"__typename":"User","name":"Spotify"}}}},
                  {"data":{"__typename":"Playlist","id":"p2","uri":"spotify:playlist:p2","name":"This Is Artist A","ownerV2":{"data":{"__typename":"User","name":"Spotify"}}}}]},
                "relatedArtists":{"totalCount":0,"items":[]}},
              "stats":{"followers":31000000,"monthlyListeners":54321098,"worldRank":0}}}}
            """.trimIndent()
        val overview = assertNotNull(parseArtistOverview(data(json), "spotify:artist:a1"))
        assertEquals(listOf("al1"), overview.albums.map { it.id })
        // The album Spotify listed again among the singles stays an album, once.
        assertEquals(listOf("s1" to "single", "e1" to "ep"), overview.singles.map { it.id to it.type })
        assertEquals(listOf("c1"), overview.compilations.map { it.id })
        assertEquals(listOf("x1" to listOf("Various Artists")), overview.appearsOn.map { album -> album.id to album.artists.map { it.name } })
        assertEquals(listOf("p1" to "Artist A"), overview.playlists.map { it.id to it.ownerName })
        // The playlists Spotify made about the artist first, then the ones listeners found them on; the entries
        // Spotify could not fill ("NotFound", "GenericError") and the one named twice are left out.
        assertEquals(listOf("p2", "p3"), overview.featuredOn.map { it.id })
        assertEquals("The essential tracks, all in one playlist.", overview.featuredOn.first().description)
        assertEquals("Formed in Agoura Hills & still touring.\nSecond line.", overview.biography)
        assertEquals(54321098L, overview.monthlyListeners)
    }

    @Test
    fun anArtistWithNothingButTracksHasEmptyShelves() {
        val json =
            """
            {"data":{"artistUnion":{"profile":{"name":"Artist A","biography":{"text":"  ","type":"BLURB"},"playlistsV2":{"totalCount":0,"items":[]}},
              "discography":{"topTracks":{"items":[]},"albums":{"items":[]},"singles":{"items":[]},"compilations":{"items":[]}},
              "relatedContent":{"appearsOn":{"items":[]},"discoveredOnV2":{"items":[{"data":{"__typename":"GenericError"}}]},"featuringV2":{"items":[]},"relatedArtists":{"items":[]}},
              "stats":{"followers":0,"monthlyListeners":0}}}}
            """.trimIndent()
        val overview = assertNotNull(parseArtistOverview(data(json), "spotify:artist:a1"))
        assertEquals(emptyList(), overview.singles + overview.compilations + overview.appearsOn)
        assertEquals(emptyList(), overview.playlists + overview.featuredOn)
        assertNull(overview.biography)
        assertNull(overview.monthlyListeners)
    }

    @Test
    fun theShapeOfAnAnswerNamesItsFieldsAndKeepsNothingItSays() {
        val answer = Json.parseToJsonElement("""{"artistUnion":{"__typename":"Artist","profile":{"name":"Secret Name","verified":true},"items":[{"uri":"spotify:x:1","type":"ALBUM"},{"uri":"spotify:x:2"}],"none":[],"gone":null}}""")
        assertEquals("{artistUnion:{__typename=Artist,profile:{name:s,verified:n},items:[2×{uri:s,type=ALBUM}],none:[],gone:null}}", answer.shape())
        assertEquals("{artistUnion:{…}}", answer.shape(depth = 1))
        val lines = ArrayList<String>()
        logInPieces("op", "x".repeat(6500), lines::add)
        assertEquals(listOf("op 1/3: " + "x".repeat(3000), "op 2/3: " + "x".repeat(3000), "op 3/3: " + "x".repeat(500)), lines)
    }

    @Test
    fun webApiTracksCarryIsrcAndExplicit() {
        val body =
            Json
                .parseToJsonElement(
                    """
                    {"total":3,"offset":0,"limit":2,"next":"https://api.spotify.com/v1/me/top/tracks?offset=2","items":[
                      {"id":"t1","uri":"spotify:track:t1","name":"Song One","duration_ms":201000,"explicit":true,"external_ids":{"isrc":"USABC2400001"},
                       "artists":[{"id":"a1","uri":"spotify:artist:a1","name":"Artist A"}],
                       "album":{"id":"al1","uri":"spotify:album:al1","name":"Album One","album_type":"album","release_date":"2024-03-01","images":[{"url":"https://i.scdn.co/image/al1","width":640,"height":640}]}},
                      {"id":null,"name":"Unavailable"}
                    ]}
                    """.trimIndent(),
                ).jsonObject
        val page = parseRestPage(body, 0, ::parseRestTrack)
        assertEquals(2, page.nextOffset)
        assertEquals(3, page.total)
        val track = page.items.single()
        assertEquals("USABC2400001", track.isrc)
        assertTrue(track.explicit)
        assertEquals(201_000, track.durationMs)
        assertEquals(listOf("Artist A"), track.artists.map { it.name })
        assertEquals("2024-03-01", track.album?.releaseDate)
    }

    @Test
    fun missingRootsAreReportedAsNull() {
        val empty = JsonObject(emptyMap())
        assertNull(parseHome(empty, emptyList()))
        assertNull(parsePlaylistPage(empty, "spotify:playlist:p1", 0, 50))
        assertNull(parseLikedSongs(empty, 0, 50))
        assertNull(parseAlbumPage(empty, "spotify:album:al1", 0, 50))
        assertNull(parseLibraryNode(empty, 0, 50))
        assertNull(parseSearch(empty, 0, 20))
        assertNull(parseUser(empty))
    }

    @Test
    fun descriptionsAreReadAsTextNotAsSpotifysHtml() {
        assertEquals(
            "Rock & roll, Tom's \"best\" <3 and more",
            "Rock &amp; roll, Tom&#x27;s &quot;best&quot; &lt;3 and <a href=spotify:playlist:abc>more</a>".spotifyPlainText(),
        )
        assertEquals("one\ntwo", "one<br/>two".spotifyPlainText())
        // Typed text that only looks like markup, and an entity Spotify never sends, stay as they are.
        assertEquals("a <3 b > c &copy;", "a <3 b > c &copy;".spotifyPlainText())
        assertEquals("🎵 hi", "&#127925; hi".spotifyPlainText())
    }
}
