package com.meld.spotify

import com.metrolist.shared.network.ExpectedHttpFailureStatusCodes
import com.metrolist.shared.network.TextResponse
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import meow.nyx.spotlib.SpotifyException
import meow.nyx.spotlib.SpotifySession
import meow.nyx.spotlib.SpotifySessionExpiredException
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.Clock

/**
 * Spotify web-player API for Meld. Every call throws a [SpotifyError]; cancellation is never
 * swallowed. The session is the JSON of spotlib's [SpotifySession], so it shares storage with
 * upstream's playlist import. Nothing here deletes a stored session except [logout].
 */
class SpotifyApi(
    http: HttpClient,
    private val loadSession: () -> String?,
    private val saveSession: (String) -> Unit,
    loadHashes: () -> String? = { null },
    saveHashes: (String) -> Unit = {},
    hashesUrl: String? = SpotifyHashRegistry.DEFAULT_URL,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val logger: (String) -> Unit = {},
    /** Where the shape of an answer is written while a parser is being written or mended; nothing by default. */
    private val shapeLogger: ((String) -> Unit)? = null,
) : AutoCloseable {
    private class Tokens(
        val access: String,
        val client: String,
    )

    private class GqlResult(
        val data: JsonObject,
        val errors: List<String>,
    )

    private val api = SpotifyWebClient(http, clock, logger)
    private val hashes =
        SpotifyHashRegistry(
            fetch = hashesUrl?.let { url -> { api.get(url).takeIf { it.status.isSuccess() }?.body } },
            load = loadHashes,
            save = saveHashes,
            clock = clock,
            log = logger,
        )

    private val authMutex = Mutex()
    private var accessUsableUntil = 0L
    private var authFailure: Pair<SpotifyError, Long>? = null

    @Volatile
    private var session: SpotifySession? = null

    @Volatile
    private var cooldownUntil = 0L

    /** Exchanges the `sp_dc` cookie for tokens; the cookie is stored only once Spotify has accepted it. */
    suspend fun login(spDc: String) {
        require(spDc.isNotBlank()) { "Empty Spotify session cookie" }
        authMutex.withLock {
            attach(SpotifySession(cookies = mapOf("sp_dc" to spDc)))
            authFailure = null
        }
        try {
            tokens()
        } catch (error: SpotifyError) {
            // Whatever the reason, the unsaved cookie must not linger in memory as if it were a session.
            authMutex.withLock { detach() }
            throw error
        }
    }

    suspend fun logout() =
        authMutex.withLock {
            detach()
            authFailure = null
            saveSession("")
        }

    override fun close() = api.close()

    suspend fun profile(): SpotifyUser = query("profileAttributes", buildJsonObject {}, ::parseUser)

    /** One level of the library tree: the root when [folderUri] is null, else the children of that folder. */
    suspend fun libraryNode(
        folderUri: String? = null,
        offset: Int = 0,
        limit: Int = 50,
    ): SpotifyPage<SpotifyLibraryItem> = library("Playlists", false, folderUri, offset, limit, ::parseLibraryNode)

    suspend fun libraryArtists(
        offset: Int = 0,
        limit: Int = 50,
    ): SpotifyPage<SpotifyArtist> = library("Artists", false, null, offset, limit, ::parseLibraryArtists)

    suspend fun libraryAlbums(
        offset: Int = 0,
        limit: Int = 50,
    ): SpotifyPage<SpotifyAlbum> = library("Albums", false, null, offset, limit, ::parseLibraryAlbums)

    /** Playlist metadata plus one page of its entries. */
    suspend fun playlist(
        playlistId: String,
        offset: Int = 0,
        limit: Int = 100,
    ): SpotifyPlaylistPage {
        val uri = "spotify:playlist:$playlistId"
        val variables =
            buildJsonObject {
                put("uri", uri)
                put("offset", offset)
                put("limit", limit)
                put("enableWatchFeedEntrypoint", false)
            }
        return query("fetchPlaylist", variables) { parsePlaylistPage(it, uri, offset, limit) }
    }

    suspend fun likedSongs(
        offset: Int = 0,
        limit: Int = 50,
    ): SpotifyPage<SpotifyTrackItem> {
        val variables =
            buildJsonObject {
                put("offset", offset)
                put("limit", limit)
            }
        return query("fetchLibraryTracks", variables) { parseLikedSongs(it, offset, limit) }
    }

    /** The album with all of its tracks, however many pages that takes. */
    suspend fun album(albumId: String): SpotifyAlbum {
        val uri = "spotify:album:$albumId"

        suspend fun fetchPage(offset: Int): Pair<SpotifyAlbum, SpotifyPage<SpotifyTrack>> {
            val variables =
                buildJsonObject {
                    put("uri", uri)
                    put("locale", "")
                    put("offset", offset)
                    put("limit", ALBUM_PAGE_SIZE)
                }
            return query("getAlbum", variables) { parseAlbumPage(it, uri, offset, ALBUM_PAGE_SIZE) }
        }

        val (album, first) = fetchPage(0)
        val tracks = first.items.toMutableList()
        var next = first.nextOffset
        while (next != null) {
            val page = fetchPage(next).second
            tracks += page.items
            next = page.nextOffset
        }
        // Guards against Spotify ignoring `offset`, which would repeat the first page.
        val unique = tracks.distinctBy(SpotifyTrack::uri)
        if (album.totalTracks != null && unique.size < album.totalTracks) {
            logger("getAlbum: read ${unique.size} of ${album.totalTracks} tracks")
        }
        return album.copy(tracks = unique)
    }

    suspend fun artist(artistId: String): SpotifyArtistOverview {
        val uri = "spotify:artist:$artistId"
        val variables =
            buildJsonObject {
                put("uri", uri)
                put("locale", "")
            }
        return query("queryArtistOverview", variables) { data ->
            shapeLogger?.let { log -> logInPieces("queryArtistOverview", data.shape(), log) }
            parseArtistOverview(data, uri)
        }
    }

    suspend fun search(
        query: String,
        offset: Int = 0,
        limit: Int = 20,
    ): SpotifySearchResult {
        val variables =
            buildJsonObject {
                put("searchTerm", searchTerm(query))
                put("offset", offset)
                put("limit", limit)
                put("numberOfTopResults", 5)
                put("includeAudiobooks", false)
                put("includeArtistHasConcertsField", false)
                put("includePreReleases", false)
                put("includeLocalConcertsField", false)
                put("includeAuthors", false)
                // What the web player's current search adds (its bundle of 2026-11-19); the older query ignores them.
                put("includeAlbumPreReleases", false)
                put("includeEpisodeContentRatingsV2", false)
                put("isPrefix", JsonNull)
                putJsonArray("sectionFilters") { add("GENERIC") }
            }
        return query("searchDesktop", variables) { parseSearch(it, offset, limit) }
    }

    suspend fun home(
        timeZone: String = TimeZone.currentSystemDefault().id,
        sectionItemsLimit: Int = 10,
    ): SpotifyHomeFeed {
        val variables =
            buildJsonObject {
                put("homeEndUserIntegration", "INTEGRATION_WEB_PLAYER")
                put("timeZone", timeZone)
                put("sp_t", "")
                put("facet", "")
                put("sectionItemsLimit", sectionItemsLimit)
                put("includeEpisodeContentRatingsV2", false)
            }
        val result = gql("home", variables)
        return parseHome(result.data, result.errors) ?: throw unexpectedShape("home", result)
    }

    /**
     * The categories of music Spotify lets its users browse by, as its own Music hub lists them under
     * "Browse all". The hub is the only source: Spotify's wider list also has podcasts, audiobooks and
     * live events, whose pages hold nothing this app plays.
     */
    suspend fun musicCategories(): List<SpotifyBrowseCategory> {
        val result = gql("browsePage", browsePageVariables(MUSIC_HUB, sectionItemsLimit = 99))
        val found = parseBrowseCategories(result.data) ?: throw unexpectedShape("browsePage", result)
        logger("Music hub: ${found.size} categories")
        return found
    }

    /** The rows of the page of one category, [uri] being a `spotify:page:` or `spotify:genre:` uri. */
    suspend fun browsePage(
        uri: String,
        sectionItemsLimit: Int = 10,
    ): SpotifyHomeFeed {
        val result = gql("browsePage", browsePageVariables(uri, sectionItemsLimit))
        return parseBrowsePage(result.data, result.errors) ?: throw unexpectedShape("browsePage", result)
    }

    private fun browsePageVariables(
        uri: String,
        sectionItemsLimit: Int,
    ) = buildJsonObject {
        putJsonObject("pagePagination") {
            put("offset", 0)
            put("limit", 10)
        }
        putJsonObject("sectionPagination") {
            put("offset", 0)
            put("limit", sectionItemsLimit)
        }
        put("uri", uri)
        put("browseEndUserIntegration", "INTEGRATION_WEB_PLAYER")
        put("includeEpisodeContentRatingsV2", false)
    }

    /** New albums from followed artists. */
    suspend fun newReleases(
        offset: Int = 0,
        limit: Int = 20,
    ): SpotifyPage<SpotifyAlbum> {
        val variables =
            buildJsonObject {
                put("offset", offset)
                put("limit", limit)
                put("onlyUnPlayedItems", false)
                putJsonArray("includedContentTypes") { add("ALBUM") }
            }
        return query("queryWhatsNewFeed", variables) { parseNewReleases(it, offset, limit) }
    }

    /**
     * One level of the playlists the user may add [itemUri] to: their own and those of others they contribute to.
     * Liked Songs and other entries that are not playlists are left out.
     */
    suspend fun editablePlaylists(
        itemUri: String,
        folderUri: String? = null,
        offset: Int = 0,
        limit: Int = 50,
    ): SpotifyPage<SpotifyLibraryItem> {
        val variables =
            buildJsonObject {
                put("offset", offset)
                put("limit", limit)
                put("textFilter", "")
                if (folderUri != null) put("folderUri", folderUri)
                putJsonArray("uris") { add(itemUri) }
            }
        return query("editablePlaylists", variables) { data ->
            parseLibraryNode(data, offset, limit, "editablePlaylists")?.also {
                val raw =
                    data
                        .obj("me")
                        ?.obj("editablePlaylists")
                        ?.objs("items")
                        .orEmpty()
                // Which of them Spotify says have the track already: the dialog marks those.
                logger("editablePlaylists: ${raw.size} items, curates=${raw.groupingBy { it["curates"].toString() }.eachCount()}")
            }
        }
    }

    suspend fun addToPlaylist(
        playlistId: String,
        trackUris: List<String>,
    ) = mutate("addToPlaylist") {
        put("playlistUri", "spotify:playlist:$playlistId")
        putJsonArray("playlistItemUris") { trackUris.forEach(::add) }
        putJsonObject("newPosition") {
            put("moveType", "BOTTOM_OF_PLAYLIST")
            put("fromUid", JsonNull)
        }
    }

    /** [uids] are the playlist-scoped [SpotifyTrackItem.uid]s, not track URIs. */
    suspend fun removeFromPlaylist(
        playlistId: String,
        uids: List<String>,
    ) = mutate("removeFromPlaylist") {
        put("playlistUri", "spotify:playlist:$playlistId")
        putJsonArray("uids") { uids.forEach(::add) }
    }

    /** Moves [uids] before [beforeUid], or to the end of the playlist when it is null. */
    suspend fun moveInPlaylist(
        playlistId: String,
        uids: List<String>,
        beforeUid: String?,
    ) = mutate("moveItemsInPlaylist") {
        put("playlistUri", "spotify:playlist:$playlistId")
        putJsonArray("uids") { uids.forEach(::add) }
        putJsonObject("newPosition") {
            put("moveType", if (beforeUid != null) "BEFORE_UID" else "BOTTOM_OF_PLAYLIST")
            put("fromUid", beforeUid)
        }
    }

    /** A null value is left as it is; an empty [description] removes the one the playlist has. */
    suspend fun editPlaylist(
        playlistId: String,
        name: String? = null,
        description: String? = null,
    ) {
        require(name == null || name.isNotBlank()) { "Empty playlist name" }
        if (name == null && description == null) return
        val op =
            listAttributesOp {
                putJsonObject("values") {
                    if (name != null) put("name", name)
                    if (!description.isNullOrEmpty()) put("description", description)
                }
                if (description?.isEmpty() == true) putJsonArray("noValue") { add("LIST_DESCRIPTION") }
            }
        playlistV2("editPlaylist", "playlist/$playlistId/changes", listChanges(op))
    }

    /** Creates an empty playlist at the top of the user's library and returns its id. */
    suspend fun createPlaylist(name: String): String {
        require(name.isNotBlank()) { "Empty playlist name" }
        val username = profile().username
        val created =
            playlistV2(
                "createPlaylist",
                "playlist",
                buildJsonObject { putJsonArray("ops") { add(listAttributesOp { putJsonObject("values") { put("name", name) } }) } },
            )
        val uri =
            created.body
                ?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                ?.str("uri")
                ?.takeIf { it.startsWith(PLAYLIST_URI) }
                ?: throw SpotifyError.Changed("createPlaylist: no playlist in the response")
        // Spotify has the playlist from here on, but it is in nobody's library until this second request.
        addToRootlist("createPlaylist", username, uri)
        return uri.removePrefix(PLAYLIST_URI)
    }

    /** Puts someone else's playlist at the top of the user's library, which is what following it means. */
    suspend fun followPlaylist(playlistId: String) = addToRootlist("followPlaylist", profile().username, PLAYLIST_URI + playlistId)

    private suspend fun addToRootlist(
        operation: String,
        username: String,
        uri: String,
    ) {
        val add =
            buildJsonObject {
                put("kind", "ADD")
                putJsonObject("add") {
                    putJsonArray("items") {
                        addJsonObject {
                            put("uri", uri)
                            putJsonObject("attributes") { put("timestamp", clock().toString()) }
                        }
                    }
                    put("addFirst", true)
                }
            }
        playlistV2(operation, "user/${username.encodeURLPathPart()}/rootlist/changes", listChanges(add))
    }

    /**
     * Takes the playlist out of the user's library. For the user's own playlist that is all the web player's
     * "Delete" does: Spotify keeps the playlist itself, and its link goes on working. For someone else's it is
     * un-following it.
     */
    suspend fun deletePlaylist(playlistId: String) {
        val username = profile().username
        val remove =
            buildJsonObject {
                put("kind", "REM")
                putJsonObject("rem") {
                    putJsonArray("items") { addJsonObject { put("uri", PLAYLIST_URI + playlistId) } }
                    put("itemsAsKey", true)
                }
            }
        playlistV2("deletePlaylist", "user/${username.encodeURLPathPart()}/rootlist/changes", listChanges(remove))
    }

    suspend fun addToLibrary(uris: List<String>) = mutate("addToLibrary") { putJsonArray("libraryItemUris") { uris.forEach(::add) } }

    suspend fun removeFromLibrary(uris: List<String>) =
        mutate("removeFromLibrary") { putJsonArray("libraryItemUris") { uris.forEach(::add) } }

    /** Public Web API; rate limited far more aggressively than GraphQL, so a 429 fails at once. */
    suspend fun topTracks(
        timeRange: String = "medium_term",
        offset: Int = 0,
        limit: Int = 50,
    ): SpotifyPage<SpotifyTrack> = parseRestPage(rest("me/top/tracks", timeRange, offset, limit), offset, ::parseRestTrack)

    suspend fun topArtists(
        timeRange: String = "medium_term",
        offset: Int = 0,
        limit: Int = 50,
    ): SpotifyPage<SpotifyArtist> = parseRestPage(rest("me/top/artists", timeRange, offset, limit), offset, ::parseRestArtist)

    private suspend fun <T : Any> library(
        filter: String,
        flatten: Boolean,
        folderUri: String?,
        offset: Int,
        limit: Int,
        parse: (JsonObject, Int, Int) -> SpotifyPage<T>?,
    ): SpotifyPage<T> {
        val variables =
            buildJsonObject {
                putJsonArray("filters") { add(filter) }
                put("order", JsonNull)
                put("textFilter", "")
                putJsonArray("features") { listOf("LIKED_SONGS", "YOUR_EPISODES_V2", "PRERELEASES", "EVENTS").forEach(::add) }
                put("limit", limit)
                put("offset", offset)
                put("flatten", flatten)
                putJsonArray("expandedFolders") {}
                put("folderUri", folderUri)
                put("includeFoldersWhenFlattening", !flatten)
            }
        return query("libraryV3", variables) { data ->
            // The first page of each list is enough to see what an entry is made of.
            if (offset == 0) shapeLogger?.let { log -> logInPieces("libraryV3[$filter]", data.shape(), log) }
            parse(data, offset, limit)?.also { page ->
                val raw =
                    data
                        .obj("me")
                        ?.obj("libraryV3")
                        ?.objs("items")
                        .orEmpty()
                if (page.items.size < raw.size) {
                    val typenames = raw.groupingBy { it.obj("item")?.str("__typename") }.eachCount()
                    logger("libraryV3[$filter]: kept ${page.items.size} of ${raw.size} items, typenames=$typenames")
                }
            }
        }
    }

    private fun listAttributesOp(newAttributes: JsonObjectBuilder.() -> Unit) =
        buildJsonObject {
            put("kind", "UPDATE_LIST_ATTRIBUTES")
            putJsonObject("updateListAttributes") { putJsonObject("newAttributes", newAttributes) }
        }

    private fun listChanges(op: JsonObject) =
        buildJsonObject {
            putJsonArray("deltas") {
                addJsonObject {
                    putJsonArray("ops") { add(op) }
                    putJsonObject("info") { putJsonObject("source") { put("client", "WEBPLAYER") } }
                }
            }
        }

    /**
     * The playlist service the web player itself writes names, descriptions and new playlists to. A write is
     * not repeated after a network or server error: it may already have been applied.
     */
    private suspend fun playlistV2(
        operation: String,
        path: String,
        body: JsonObject,
    ): TextResponse {
        val response =
            execute(retryTransient = false, maxRateLimitWaitMs = MAX_RATE_LIMIT_WAIT_MS) { tokens ->
                api.post("$SPOTIFY_PLAYLIST_URL/$path") {
                    attributes.put(ExpectedHttpFailureStatusCodes, setOf(401, 429))
                    webPlayerHeaders(tokens)
                    header("spotify-app-version", SPOTIFY_APP_VERSION)
                    header("client-token", tokens.client)
                    contentType(ContentType.Application.Json.withParameter("charset", "UTF-8"))
                    setBody(body.toString())
                }
            }
        checkStatus(operation, response)
        return response
    }

    private suspend fun mutate(
        operation: String,
        variables: JsonObjectBuilder.() -> Unit,
    ) {
        gql(operation, buildJsonObject(variables), mutation = true)
    }

    private suspend fun <T : Any> query(
        operation: String,
        variables: JsonObject,
        parse: (JsonObject) -> T?,
    ): T {
        val result = gql(operation, variables)
        return parse(result.data) ?: throw unexpectedShape(operation, result)
    }

    private fun unexpectedShape(
        operation: String,
        result: GqlResult,
    ): SpotifyError =
        serviceFailure(result.errors)
            ?: SpotifyError.Changed("$operation: unexpected response shape ${result.errors.joinToString("; ")}".trim())

    // The gateway answers 200 and says in the error which of Spotify's services failed behind it, and how:
    // "Failed call to collection-view with status '503'". That passes by itself, it is not Spotify having changed.
    // Or, for a service the gateway reaches another way, with the name of the failure: "DEADLINE_EXCEEDED: CallOptions
    // deadline exceeded" is that service taking too long.
    private fun serviceFailure(errors: List<String>): SpotifyError.Unavailable? =
        errors.firstNotNullOfOrNull(SERVICE_FAILURE::find)?.let { SpotifyError.Unavailable(it.groupValues[1].toInt()) }
            ?: SERVICE_FAILURE_NAMES.firstNotNullOfOrNull { (name, status) -> status.takeIf { errors.any { name in it } } }?.let(SpotifyError::Unavailable)

    private suspend fun gql(
        operation: String,
        variables: JsonObject,
        mutation: Boolean = false,
    ): GqlResult {
        val tried = HashSet<String>()
        var refreshed = false
        while (true) {
            val hash = hashes.candidates(operation).firstOrNull { it !in tried }
            if (hash == null) {
                if (refreshed) throw SpotifyError.Changed("$operation: Spotify rejected every known query hash")
                refreshed = true
                hashes.refresh()
                continue
            }
            tried += hash
            val body =
                buildJsonObject {
                    put("variables", variables)
                    put("operationName", operation)
                    putJsonObject("extensions") {
                        putJsonObject("persistedQuery") {
                            put("version", 1)
                            put("sha256Hash", hash)
                        }
                    }
                }.toString()
            // A mutation is not repeated after a network or server error: it may already have been applied.
            val response =
                execute(retryTransient = !mutation, maxRateLimitWaitMs = MAX_RATE_LIMIT_WAIT_MS) { tokens ->
                    api.post(SPOTIFY_PATHFINDER_URL, MAX_RESPONSE_BYTES) {
                        attributes.put(ExpectedHttpFailureStatusCodes, setOf(401, 412, 429))
                        webPlayerHeaders(tokens)
                        header("spotify-app-version", SPOTIFY_APP_VERSION)
                        header("client-token", tokens.client)
                        contentType(ContentType.Application.Json)
                        setBody(body)
                    }
                }
            val result = readGql(operation, response, mutation)
            if (result != null) {
                hashes.markAccepted(operation, hash)
                return result
            }
            logger("$operation: query hash rejected, trying the next known one")
        }
    }

    /** Returns null when Spotify does not know the persisted query hash. */
    private fun readGql(
        operation: String,
        response: TextResponse,
        mutation: Boolean,
    ): GqlResult? {
        if (response.status.value == 412) return null
        val root = readJson(operation, response)
        val errors = root.objs("errors").map { it.str("message") ?: "Unknown GraphQL error" }
        if (errors.any { it.contains("PersistedQueryNotFound", ignoreCase = true) }) return null
        val data = root.obj("data") ?: JsonObject(emptyMap())
        if (errors.isNotEmpty()) {
            if (mutation || data.values.all { it is JsonNull }) {
                throw serviceFailure(errors) ?: SpotifyError.Changed("$operation: ${errors.joinToString("; ")}")
            }
            logger("$operation: ${errors.size} partial GraphQL errors, first: ${errors.first()}")
        }
        return GqlResult(data, errors)
    }

    private suspend fun rest(
        path: String,
        timeRange: String,
        offset: Int,
        limit: Int,
    ): JsonObject {
        val response =
            execute(retryTransient = true, maxRateLimitWaitMs = 0) { tokens ->
                api.get("https://api.spotify.com/v1/$path") {
                    attributes.put(ExpectedHttpFailureStatusCodes, setOf(401, 429))
                    webPlayerHeaders(tokens)
                    parameter("time_range", timeRange)
                    parameter("limit", limit)
                    parameter("offset", offset)
                }
            }
        return readJson(path, response)
    }

    private fun HttpRequestBuilder.webPlayerHeaders(tokens: Tokens) {
        header(HttpHeaders.Accept, "application/json")
        header(HttpHeaders.Origin, "https://open.spotify.com")
        header(HttpHeaders.Referrer, "https://open.spotify.com/")
        header("app-platform", "WebPlayer")
        header(HttpHeaders.Authorization, "Bearer ${tokens.access}")
    }

    private fun readJson(
        operation: String,
        response: TextResponse,
    ): JsonObject {
        checkStatus(operation, response)
        return response.body?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?: throw SpotifyError.Changed("$operation: unreadable response")
    }

    private fun checkStatus(
        operation: String,
        response: TextResponse,
    ) {
        val status = response.status.value
        if (status == 403) throw SpotifyError.Forbidden(operation)
        if (status !in 200..299) throw SpotifyError.Changed("$operation: HTTP $status")
    }

    /**
     * Sends one request with valid tokens. Handles 401 (one forced refresh), 429 (one wait of at
     * most [maxRateLimitWaitMs]) and, when [retryTransient], one retry of a network or 5xx failure.
     */
    private suspend fun execute(
        retryTransient: Boolean,
        maxRateLimitWaitMs: Long,
        call: suspend (Tokens) -> TextResponse,
    ): TextResponse {
        var refreshed = false
        var rateLimited = false
        var retried = !retryTransient
        while (true) {
            val pending = cooldownUntil - clock()
            if (pending > maxRateLimitWaitMs) throw SpotifyError.RateLimited((pending + 999) / 1000)
            if (pending > 0) delay(pending + Random.nextLong(RATE_LIMIT_JITTER_MS))
            val tokens = tokens()
            val response =
                try {
                    call(tokens)
                } catch (error: IOException) {
                    if (retried) throw SpotifyError.Offline(error)
                    null
                }
            val status = response?.status?.value
            when {
                response == null || status in 500..599 -> {
                    if (retried) throw SpotifyError.Unavailable(status ?: 0)
                    retried = true
                    delay(TRANSIENT_RETRY_DELAY_MS)
                }

                status == 401 -> {
                    if (refreshed) throw SpotifyError.SessionExpired()
                    refreshed = true
                    invalidate(tokens)
                }

                status == 429 -> {
                    val wait = retryAfterMs(response.headers)
                    // Capped so a bogus Retry-After cannot lock the integration out until restart.
                    cooldownUntil = clock() + wait.coerceAtMost(MAX_COOLDOWN_MS)
                    if (rateLimited || wait > maxRateLimitWaitMs) throw SpotifyError.RateLimited((wait + 999) / 1000)
                    rateLimited = true
                }

                else -> {
                    return response
                }
            }
        }
    }

    private fun retryAfterMs(headers: Headers): Long {
        val value = headers[HttpHeaders.RetryAfter] ?: return DEFAULT_RETRY_AFTER_MS
        val millis = value.toLongOrNull()?.times(1000) ?: runCatching { value.fromHttpToGmtDate().timestamp - clock() }.getOrNull()
        return (millis ?: DEFAULT_RETRY_AFTER_MS).coerceAtLeast(0)
    }

    /** Valid tokens, refreshed by at most one caller at a time. */
    private suspend fun tokens(): Tokens =
        authMutex.withLock {
            authFailure?.let { (error, until) -> if (clock() < until) throw error }
            var current = session ?: storedSession()?.also(::attach) ?: throw SpotifyError.NotLoggedIn()
            val now = clock()
            try {
                // A token expires on Spotify's clock, so it is read against that one where it is known: a device
                // whose clock is an hour ahead would otherwise take every token for expired the moment it gets it.
                var trustedUntil = accessUsableUntil
                var access = current.accessToken?.takeIf { api.spotifyNow() < trustedUntil }
                if (access == null) {
                    val token = api.fetchAccessToken()
                    access = token.accessToken ?: throw SpotifyError.Changed("Spotify returned no access token")
                    current = current.copy(accessToken = access, accessTokenExpiresAtMs = token.accessTokenExpirationTimestampMs)
                    // The floor keeps a clock set ahead, where Spotify's time is not known, from refreshing on every
                    // request; a token used past its real expiry is caught by the 401 handling instead.
                    trustedUntil = usableUntil(token.accessTokenExpirationTimestampMs).coerceAtLeast(api.spotifyNow() + MIN_TOKEN_TRUST_MS)
                }
                var client = current.clientToken?.takeIf { now - (current.clientTokenFetchedAtMs ?: 0) < CLIENT_TOKEN_TTL_MS }
                if (client == null) {
                    client = api.fetchClientToken()
                    current = current.copy(clientToken = client, clientTokenFetchedAtMs = now)
                }
                // Set even when nothing else changed: Spotify hands the same token out again while it lasts, and
                // the floor above has to hold for it too.
                accessUsableUntil = trustedUntil
                if (current != session) {
                    session = current
                    saveSession(json.encodeToString(SpotifySession.serializer(), current))
                }
                Tokens(access, client)
            } catch (error: SpotifySessionExpiredException) {
                throw authFailed(SpotifyError.SessionExpired(error), AUTH_FAILURE_TTL_MS)
            } catch (error: SpotifyTokenStatusException) {
                // Too many requests and a failing server pass by themselves: they are not Spotify having changed.
                throw when {
                    error.status == 429 -> authFailed(SpotifyError.RateLimited(AUTH_FAILURE_TTL_MS / 1000), AUTH_FAILURE_TTL_MS)
                    error.status >= 500 -> authFailed(SpotifyError.Unavailable(error.status), OFFLINE_TTL_MS)
                    else -> authFailed(SpotifyError.Changed("Spotify token exchange failed", error), AUTH_FAILURE_TTL_MS)
                }
            } catch (error: SpotifyException) {
                throw authFailed(SpotifyError.Changed("Spotify token exchange failed", error), AUTH_FAILURE_TTL_MS)
            } catch (error: IOException) {
                throw authFailed(SpotifyError.Offline(error), OFFLINE_TTL_MS)
            }
        }

    // Remembered briefly so callers queued on the mutex fail at once instead of each repeating the exchange.
    private fun authFailed(
        error: SpotifyError,
        ttlMs: Long,
    ): SpotifyError = error.also { authFailure = it to clock() + ttlMs }

    private suspend fun invalidate(stale: Tokens) =
        authMutex.withLock {
            val current = session
            if (current?.accessToken == stale.access) session = current.copy(accessToken = null, clientToken = null)
        }

    private fun usableUntil(expiresAtMs: Long?): Long = (expiresAtMs ?: 0) - EXPIRY_MARGIN_MS

    private fun attach(attached: SpotifySession) {
        detach()
        attached.cookies.forEach { (name, value) -> api.storeCookie(name, value) }
        accessUsableUntil = usableUntil(attached.accessTokenExpiresAtMs)
        session = attached
    }

    private fun detach() {
        session = null
        api.clearCookies()
    }

    private fun storedSession(): SpotifySession? =
        loadSession()
            ?.takeIf(String::isNotBlank)
            ?.let { runCatching { json.decodeFromString(SpotifySession.serializer(), it) }.getOrNull() }
            ?.takeIf(SpotifySession::hasLoginCookie)

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        const val ALBUM_PAGE_SIZE = 50
        const val PLAYLIST_URI = "spotify:playlist:"
        const val EXPIRY_MARGIN_MS = 60_000L
        const val MIN_TOKEN_TRUST_MS = 60_000L
        const val CLIENT_TOKEN_TTL_MS = 13L * 24 * 3600_000
        const val AUTH_FAILURE_TTL_MS = 30_000L
        const val OFFLINE_TTL_MS = 5_000L
        const val MAX_RATE_LIMIT_WAIT_MS = 5_000L
        const val MAX_COOLDOWN_MS = 60_000L
        const val DEFAULT_RETRY_AFTER_MS = 2_000L

        // Spotify refuses a longer search term outright ("cannot be longer than 250").
        const val MAX_SEARCH_TERM = 250
        val SERVICE_FAILURE = Regex("""with status '(5\d\d)'""")
        val SERVICE_FAILURE_NAMES = mapOf("DEADLINE_EXCEEDED" to 504, "UNAVAILABLE:" to 503)

        // The start of [query] that Spotify takes, never ending in half of a two-unit character.
        fun searchTerm(query: String): String =
            query.take(MAX_SEARCH_TERM).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
        const val RATE_LIMIT_JITTER_MS = 250L
        const val TRANSIENT_RETRY_DELAY_MS = 500L
    }
}
