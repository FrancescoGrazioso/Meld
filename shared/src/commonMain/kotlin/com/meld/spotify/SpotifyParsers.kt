package com.meld.spotify

import io.ktor.http.decodeURLPart
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.time.Instant

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.objs(key: String): List<JsonObject> = arr(key)?.filterIsInstance<JsonObject>().orEmpty()

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private val MARKUP = Regex("</?(?:a|b|i|u|em|strong|p|span)(?:\\s[^<>]*)?>", RegexOption.IGNORE_CASE)
private val LINE_BREAK = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|amp|lt|gt|quot|apos|nbsp);")

/**
 * A playlist description as text. Spotify sends it as HTML: its own descriptions link to other playlists
 * with `<a href=spotify:...>`, and what a user typed comes back with `&`, `<` and quotes as entities.
 * Only the tags Spotify uses are removed, so a typed "<3" survives.
 */
internal fun String.spotifyPlainText(): String =
    replace(LINE_BREAK, "\n")
        .replace(MARKUP, "")
        .replace(ENTITY) { match ->
            val name = match.groupValues[1]
            when {
                name.startsWith("#x") || name.startsWith("#X") -> name.drop(2).toIntOrNull(16)?.let(::codePointText)
                name.startsWith("#") -> name.drop(1).toIntOrNull()?.let(::codePointText)
                name == "amp" -> "&"
                name == "lt" -> "<"
                name == "gt" -> ">"
                name == "quot" -> "\""
                name == "apos" -> "'"
                else -> " "
            } ?: match.value
        }.trim()

private fun codePointText(code: Int): String? =
    when {
        code in 0x20..0xD7FF || code in 0xE000..0xFFFF || code == 0x0A -> code.toChar().toString()
        code in 0x10000..0x10FFFF -> {
            val offset = code - 0x10000
            charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
        }
        else -> null
    }

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun String.spotifyId(): String = substringAfterLast(':')

/** [rawCount] is the number of entries Spotify returned, before any was dropped by parsing. */
internal fun <T> page(
    items: List<T>,
    rawCount: Int,
    total: Int?,
    offset: Int,
    limit: Int,
): SpotifyPage<T> {
    val end = offset + rawCount
    val hasMore = rawCount > 0 && if (total != null) end < total else rawCount >= limit
    return SpotifyPage(items, total, end.takeIf { hasMore })
}

private fun <T> JsonObject?.pageOf(
    offset: Int,
    limit: Int,
    parse: (JsonObject) -> T?,
): SpotifyPage<T> =
    page(
        items = this?.objs("items").orEmpty().mapNotNull(parse),
        rawCount = this?.arr("items")?.size ?: 0,
        total = this?.int("totalCount"),
        offset = offset,
        limit = limit,
    )

private fun JsonObject?.images(): List<SpotifyImage> =
    this?.objs("sources").orEmpty().mapNotNull { source ->
        source.str("url")?.let { SpotifyImage(it, source.int("width"), source.int("height")) }
    }

internal fun parseUser(data: JsonObject): SpotifyUser? {
    val profile = data.obj("me")?.obj("profile") ?: return null
    val uri = profile.str("uri") ?: return null
    val id = uri.spotifyId()
    return SpotifyUser(id, uri, profile.str("name"), profile.obj("avatar").images(), profile.str("username") ?: id.decodeURLPart())
}

private fun parseArtist(
    data: JsonObject,
    uri: String? = data.str("uri"),
): SpotifyArtist? {
    if (uri == null || !uri.startsWith("spotify:artist:")) return null
    val name = data.obj("profile")?.str("name") ?: data.str("name") ?: return null
    return SpotifyArtist(uri.spotifyId(), uri, name, data.obj("visuals")?.obj("avatarImage").images())
}

private fun JsonObject.artists(): List<SpotifyArtist> = obj("artists")?.objs("items").orEmpty().mapNotNull { parseArtist(it) }

private fun parseAlbum(
    data: JsonObject,
    uri: String? = data.str("uri"),
): SpotifyAlbum? {
    if (uri == null || !uri.startsWith("spotify:album:")) return null
    val date = data.obj("date")
    return SpotifyAlbum(
        id = uri.spotifyId(),
        uri = uri,
        name = data.str("name").orEmpty(),
        type = (data.str("type") ?: data.str("albumType"))?.lowercase(),
        artists = data.artists(),
        images = data.obj("coverArt").images(),
        releaseDate = date?.str("isoString") ?: date?.int("year")?.toString(),
    )
}

private fun parsePlaylist(
    data: JsonObject,
    uri: String? = data.str("uri"),
): SpotifyPlaylist? {
    if (uri == null || !uri.startsWith("spotify:playlist:")) return null
    val owner = data.obj("ownerV2")?.obj("data")
    val capabilities = data.obj("currentUserCapabilities")
    return SpotifyPlaylist(
        id = uri.spotifyId(),
        uri = uri,
        name = data.str("name").orEmpty(),
        description = data.str("description")?.spotifyPlainText(),
        images =
            data
                .obj("images")
                ?.objs("items")
                .orEmpty()
                .flatMap { it.images() },
        ownerId = owner?.str("uri")?.spotifyId() ?: owner?.str("id"),
        ownerName = owner?.str("name"),
        trackCount = data.obj("content")?.int("totalCount"),
        // As the web player reads them: a playlist anyone with the link may contribute to is not edited from it.
        canEditItems = capabilities?.bool("canEditItems")?.let { it && data.str("basePermission") != "CONTRIBUTOR" },
        canEditDetails = capabilities?.bool("canEditMetadata"),
    )
}

/** Returns null for anything that is not a named Spotify track, so episodes and local files never pose as tracks. */
internal fun parseTrack(
    data: JsonObject,
    uri: String? = data.str("uri") ?: data.str("_uri"),
    album: SpotifyAlbum? = data.obj("albumOfTrack")?.let { parseAlbum(it) },
): SpotifyTrack? {
    if (uri == null || !uri.startsWith("spotify:track:")) return null
    if (data.str("__typename").let { it != null && it != "Track" }) return null
    val name = data.str("name")?.takeIf(String::isNotBlank) ?: return null
    return SpotifyTrack(
        id = uri.spotifyId(),
        uri = uri,
        name = name,
        artists = data.artists(),
        album = album,
        durationMs =
            data.obj("duration")?.long("totalMilliseconds")
                ?: data.obj("trackDuration")?.long("totalMilliseconds")
                ?: data.long("durationMs")
                ?: 0,
        explicit = data.obj("contentRating")?.str("label") == "EXPLICIT",
        playable = data.obj("playability")?.bool("playable"),
    )
}

private fun parseTrackItem(
    entry: JsonObject,
    wrapperKey: String,
): SpotifyTrackItem {
    val wrapper = entry.obj(wrapperKey)
    val data = wrapper?.obj("data")
    val uri = wrapper?.str("_uri") ?: wrapper?.str("uri") ?: data?.str("uri")
    return SpotifyTrackItem(
        uid = entry.str("uid") ?: wrapper?.str("uid"),
        uri = uri,
        addedAt = entry.obj("addedAt")?.str("isoString"),
        track = data?.let { parseTrack(it, uri) },
    )
}

internal fun parsePlaylistPage(
    data: JsonObject,
    playlistUri: String,
    offset: Int,
    limit: Int,
): SpotifyPlaylistPage? {
    val root = data.obj("playlistV2") ?: return null
    val playlist = parsePlaylist(root, playlistUri) ?: return null
    return SpotifyPlaylistPage(playlist, root.obj("content").pageOf(offset, limit) { parseTrackItem(it, "itemV2") })
}

internal fun parseLikedSongs(
    data: JsonObject,
    offset: Int,
    limit: Int,
): SpotifyPage<SpotifyTrackItem>? {
    val tracks = data.obj("me")?.obj("library")?.obj("tracks") ?: return null
    return tracks.pageOf(offset, limit) { parseTrackItem(it, "track") }
}

private fun <T> parseLibrary(
    data: JsonObject,
    offset: Int,
    limit: Int,
    list: String = "libraryV3",
    parse: (typename: String, wrapper: JsonObject, itemData: JsonObject?, entry: JsonObject) -> T?,
): SpotifyPage<T>? {
    val library = data.obj("me")?.obj(list) ?: return null
    return library.pageOf(offset, limit) { entry ->
        entry.obj("item")?.let { parse(it.str("__typename").orEmpty(), it, it.obj("data"), entry) }
    }
}

/** When an entry of the library was added and last played, as Spotify dates them (`{"isoString": …}`); null when it says neither. */
private fun JsonObject.libraryDates(): SpotifyLibraryDates? {
    fun date(name: String) = obj(name)?.str("isoString")?.let { iso -> runCatching { Instant.parse(iso).toEpochMilliseconds() }.getOrNull() }
    val added = date("addedAt")
    val played = date("playedAt")
    return if (added == null && played == null) null else SpotifyLibraryDates(added, played)
}

// Typenames are matched by substring because Spotify has shipped several wrapper names for the same thing.
private fun parseLibraryPlaylist(
    wrapper: JsonObject,
    data: JsonObject?,
): SpotifyPlaylist? = data?.takeIf { it.str("__typename") == "Playlist" }?.let { parsePlaylist(it, wrapper.str("_uri") ?: it.str("uri")) }

/** One level of the playlist tree; [list] is `editablePlaylists` for the playlists the user may add to. */
internal fun parseLibraryNode(
    data: JsonObject,
    offset: Int,
    limit: Int,
    list: String = "libraryV3",
): SpotifyPage<SpotifyLibraryItem>? =
    parseLibrary(data, offset, limit, list) { typename, wrapper, itemData, entry ->
        when {
            typename.contains("Playlist", ignoreCase = true) -> {
                // `curates` is only sent with the playlists a given track may be added to: the playlist has that track.
                parseLibraryPlaylist(wrapper, itemData)
                    ?.copy(containsItem = entry.bool("curates"), library = entry.libraryDates())
                    ?.let(SpotifyLibraryItem::Playlist)
            }

            typename.contains("Folder", ignoreCase = true) -> {
                val uri = wrapper.str("_uri") ?: itemData?.str("uri")
                val name = itemData?.str("name") ?: wrapper.str("name")
                if (uri == null || name == null) return@parseLibrary null
                // The library sends the folders and the playlists inside separately; older answers sent one total.
                val counted = listOfNotNull(itemData?.int("folderCount"), itemData?.int("playlistCount")).takeIf { it.isNotEmpty() }?.sum()
                val children = counted ?: itemData?.int("totalLength") ?: itemData?.int("numberOfItems") ?: wrapper.int("totalLength") ?: 0
                SpotifyLibraryItem.Folder(SpotifyFolder(uri, name, children, entry.libraryDates()))
            }

            else -> {
                null
            }
        }
    }

internal fun parseLibraryArtists(
    data: JsonObject,
    offset: Int,
    limit: Int,
): SpotifyPage<SpotifyArtist>? =
    parseLibrary(data, offset, limit) { typename, wrapper, itemData, entry ->
        itemData
            ?.takeIf { typename.contains("Artist", ignoreCase = true) }
            ?.let { parseArtist(it, wrapper.str("_uri") ?: it.str("uri")) }
            ?.copy(library = entry.libraryDates())
    }

internal fun parseLibraryAlbums(
    data: JsonObject,
    offset: Int,
    limit: Int,
): SpotifyPage<SpotifyAlbum>? =
    parseLibrary(data, offset, limit) { typename, wrapper, itemData, entry ->
        itemData
            ?.takeIf { typename.contains("Album", ignoreCase = true) }
            ?.let { parseAlbum(it, wrapper.str("_uri") ?: it.str("uri")) }
            ?.copy(library = entry.libraryDates())
    }

/** One page of an album: the album itself (without tracks) and that page of its tracks. */
internal fun parseAlbumPage(
    data: JsonObject,
    albumUri: String,
    offset: Int,
    limit: Int,
): Pair<SpotifyAlbum, SpotifyPage<SpotifyTrack>>? {
    val root = data.obj("albumUnion") ?: return null
    val tracksNode = root.obj("tracksV2")
    val album = parseAlbum(root, albumUri)?.copy(totalTracks = tracksNode?.int("totalCount")) ?: return null
    return album to tracksNode.pageOf(offset, limit) { entry -> entry.obj("track")?.let { parseTrack(it, album = album) } }
}

internal fun parseArtistOverview(
    data: JsonObject,
    artistUri: String,
): SpotifyArtistOverview? {
    val root = data.obj("artistUnion") ?: return null
    val artist = parseArtist(root, artistUri) ?: return null
    val discography = root.obj("discography")
    val related = root.obj("relatedContent")
    val profile = root.obj("profile")
    val albums = discography?.obj("albums").releases()
    val singles = discography?.obj("singles").releases()
    val compilations = discography?.obj("compilations").releases()
    // A release is in one group only. Should Spotify ever repeat one, it stays where it was first.
    val own = HashSet<String>()
    return SpotifyArtistOverview(
        artist = artist,
        topTracks =
            discography
                ?.obj("topTracks")
                ?.objs("items")
                .orEmpty()
                .mapNotNull { entry -> entry.obj("track")?.let { parseTrack(it) } },
        relatedArtists =
            related
                ?.obj("relatedArtists")
                ?.objs("items")
                .orEmpty()
                .mapNotNull { parseArtist(it) },
        albums = albums.filter { own.add(it.uri) },
        singles = singles.filter { own.add(it.uri) },
        compilations = compilations.filter { own.add(it.uri) },
        appearsOn = related?.obj("appearsOn").releases().filter { own.add(it.uri) },
        playlists = profile?.obj("playlistsV2").playlists(),
        featuredOn = (related?.obj("featuringV2").playlists() + related?.obj("discoveredOnV2").playlists()).distinctBy(SpotifyPlaylist::uri),
        biography =
            profile
                ?.obj("biography")
                ?.str("text")
                ?.spotifyPlainText()
                ?.takeIf(String::isNotBlank),
        monthlyListeners = root.obj("stats")?.long("monthlyListeners")?.takeIf { it > 0 },
    )
}

/** The releases of one group of an artist's discography. Each entry wraps its release in a list of its own. */
private fun JsonObject?.releases(): List<SpotifyAlbum> =
    this
        ?.objs("items")
        .orEmpty()
        .flatMap { group -> group.obj("releases")?.objs("items").orEmpty() }
        .mapNotNull { parseAlbum(it) }
        .distinctBy(SpotifyAlbum::uri)

/** The playlists of one shelf of an artist's page. One Spotify no longer has comes as a "NotFound" entry and is left out. */
private fun JsonObject?.playlists(): List<SpotifyPlaylist> =
    this
        ?.objs("items")
        .orEmpty()
        .mapNotNull { item -> (item.obj("data") ?: item).let { parsePlaylist(it) } }
        .filter { it.name.isNotBlank() }
        .distinctBy(SpotifyPlaylist::uri)

private fun JsonObject.wrapped(
    wrapperType: String,
    dataType: String,
): JsonObject? = takeIf { str("__typename") == wrapperType }?.obj("data")?.takeIf { it.str("__typename") == dataType }

internal fun parseSearch(
    data: JsonObject,
    offset: Int,
    limit: Int,
): SpotifySearchResult? {
    val root = data.obj("searchV2") ?: return null
    return SpotifySearchResult(
        tracks =
            root.obj("tracksV2").pageOf(offset, limit) { entry ->
                val wrapper = entry.obj("item")
                val track = wrapper?.wrapped("TrackResponseWrapper", "Track")
                track?.let { parseTrack(it, wrapper.str("_uri") ?: wrapper.str("uri") ?: it.str("uri")) }
            },
        albums =
            root.obj("albumsV2").pageOf(offset, limit) { entry ->
                entry.wrapped("AlbumResponseWrapper", "Album")?.let { parseAlbum(it) }
            },
        artists =
            root.obj("artists").pageOf(offset, limit) { entry ->
                entry.wrapped("ArtistResponseWrapper", "Artist")?.let { parseArtist(it) }
            },
        playlists =
            root.obj("playlists").pageOf(offset, limit) { entry ->
                entry.wrapped("PlaylistResponseWrapper", "Playlist")?.let { parsePlaylist(it) }
            },
    )
}

internal fun parseNewReleases(
    data: JsonObject,
    offset: Int,
    limit: Int,
): SpotifyPage<SpotifyAlbum>? {
    val feed = data.obj("whatsNewFeedItems") ?: return null
    return feed.pageOf(offset, limit) { entry -> entry.obj("content")?.wrapped("AlbumResponseWrapper", "Album")?.let { parseAlbum(it) } }
}

internal fun parseHome(
    data: JsonObject,
    partialErrors: List<String>,
): SpotifyHomeFeed? {
    val home = data.obj("home") ?: return null
    val sections =
        home
            .obj("sectionContainer")
            ?.obj("sections")
            ?.objs("items")
            .orEmpty()
            .mapNotNull(::parseHomeSection)
    return SpotifyHomeFeed(home.obj("greeting")?.str("transformedLabel"), sections, partialErrors)
}

/** Spotify's Music hub, the page its "Music" card opens: the same id for every account and country. */
internal const val MUSIC_HUB = "spotify:page:0JQ5DAqbMKFSi39LMRT0Cy"

/**
 * The categories a hub page lists: the cards of its grid sections, each leading to a page of its own.
 * A hub's other sections are rows of playlists and albums, and its last card leads out to every category
 * of Spotify, music or not: neither is a category of this hub.
 */
internal fun parseBrowseCategories(data: JsonObject): List<SpotifyBrowseCategory>? {
    val sections = data.obj("browse")?.obj("sections")?.objs("items") ?: return null
    return sections
        .filter { it.obj("data")?.str("__typename") == "BrowseGridSectionData" }
        .flatMap { it.obj("sectionItems")?.objs("items").orEmpty() }
        .mapNotNull { item ->
            val uri = item.str("uri")?.takeIf { it.startsWith("spotify:page:") } ?: return@mapNotNull null
            val title =
                item
                    .obj("content")
                    ?.obj("data")
                    ?.obj("data")
                    ?.obj("cardRepresentation")
                    ?.obj("title")
            (title?.str("transformedLabel") ?: title?.str("translatedBaseText"))?.takeIf { it.isNotBlank() }?.let { SpotifyBrowseCategory(uri, it) }
        }.distinctBy { it.uri }
}

/** The page of one category, as rows like those of the home feed. */
internal fun parseBrowsePage(
    data: JsonObject,
    partialErrors: List<String>,
): SpotifyHomeFeed? {
    val browse = data.obj("browse") ?: return null
    val sections =
        browse
            .obj("sections")
            ?.objs("items")
            .orEmpty()
            .mapNotNull(::parseHomeSection)
    return SpotifyHomeFeed(browse.obj("header")?.obj("title")?.str("transformedLabel"), sections, partialErrors)
}

private fun parseHomeSection(section: JsonObject): SpotifyHomeSection? {
    val typename = section.obj("data")?.str("__typename") ?: return null
    val title = section.obj("data")?.obj("title")
    val sectionItems = section.obj("sectionItems")
    val items = sectionItems?.objs("items").orEmpty().mapNotNull { it.obj("content")?.let(::parseHomeItem) }
    if (items.isEmpty()) return null
    return SpotifyHomeSection(
        uri = section.str("uri").orEmpty(),
        title = title?.str("transformedLabel") ?: title?.str("translatedBaseText") ?: title?.str("text"),
        typename = typename,
        totalCount = sectionItems?.int("totalCount") ?: 0,
        items = items,
    )
}

private fun parseHomeItem(content: JsonObject): SpotifyHomeItem? {
    val data = content.obj("data") ?: return null
    return when (content.str("__typename")) {
        "PlaylistResponseWrapper" -> {
            parsePlaylist(data)?.let { playlist ->
                SpotifyHomeItem.Playlist(
                    playlist = playlist,
                    format = data.str("format"),
                    colorHex =
                        data
                            .obj("images")
                            ?.objs("items")
                            ?.firstOrNull()
                            ?.obj("extractedColors")
                            ?.obj("colorDark")
                            ?.str("hex"),
                    madeFor = data.objs("attributes").firstOrNull { it.str("key") == "madeFor.username" }?.str("value"),
                )
            }
        }

        "AlbumResponseWrapper" -> {
            parseAlbum(data)?.let(SpotifyHomeItem::Album)
        }

        "ArtistResponseWrapper" -> {
            parseArtist(data)?.let(SpotifyHomeItem::Artist)
        }

        else -> {
            null
        }
    }
}

/** Parses a paging object of the public Web API (`items`, `total`, `next`). */
internal fun <T> parseRestPage(
    body: JsonObject,
    offset: Int,
    parse: (JsonObject) -> T?,
): SpotifyPage<T> {
    val rawCount = body.arr("items")?.size ?: 0
    return SpotifyPage(
        items = body.objs("items").mapNotNull(parse),
        total = body.int("total"),
        nextOffset = (offset + rawCount).takeIf { rawCount > 0 && body.str("next") != null },
    )
}

private fun JsonObject.restImages(): List<SpotifyImage> =
    objs("images").mapNotNull { image -> image.str("url")?.let { SpotifyImage(it, image.int("width"), image.int("height")) } }

internal fun parseRestArtist(artist: JsonObject): SpotifyArtist? {
    val id = artist.str("id") ?: return null
    return SpotifyArtist(id, artist.str("uri") ?: "spotify:artist:$id", artist.str("name").orEmpty(), artist.restImages())
}

internal fun parseRestTrack(track: JsonObject): SpotifyTrack? {
    val id = track.str("id") ?: return null
    val name = track.str("name")?.takeIf(String::isNotBlank) ?: return null
    return SpotifyTrack(
        id = id,
        uri = track.str("uri") ?: "spotify:track:$id",
        name = name,
        artists = track.objs("artists").mapNotNull(::parseRestArtist),
        album =
            track.obj("album")?.let { album ->
                album.str("id")?.let { albumId ->
                    SpotifyAlbum(
                        id = albumId,
                        uri = album.str("uri") ?: "spotify:album:$albumId",
                        name = album.str("name").orEmpty(),
                        type = album.str("album_type"),
                        images = album.restImages(),
                        releaseDate = album.str("release_date"),
                    )
                }
            },
        durationMs = track.long("duration_ms") ?: 0,
        explicit = track.bool("explicit") ?: false,
        isrc = track.obj("external_ids")?.str("isrc"),
    )
}
