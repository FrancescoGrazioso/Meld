package com.meld.spotify

import com.meld.MeldReports

/**
 * One page of a Spotify listing. [nextOffset] is derived from Spotify's own total and the raw
 * item count of the response, never from [items], which may be shorter after parsing.
 */
data class SpotifyPage<T>(
    val items: List<T>,
    val total: Int?,
    val nextOffset: Int?,
)

data class SpotifyImage(
    val url: String,
    val width: Int? = null,
    val height: Int? = null,
)

data class SpotifyUser(
    val id: String,
    val uri: String,
    val name: String?,
    val images: List<SpotifyImage> = emptyList(),
    /** What the playlist service knows the account by; not always the id. */
    val username: String = id,
)

data class SpotifyArtist(
    val id: String,
    val uri: String,
    val name: String,
    val images: List<SpotifyImage> = emptyList(),
    /** In the user's library only: when it was added to it and when it was last played on Spotify. */
    val library: SpotifyLibraryDates? = null,
)

/** What Spotify says of an entry of the user's library, in milliseconds since 1970; null where it does not say. */
data class SpotifyLibraryDates(
    val addedAt: Long?,
    val playedAt: Long?,
)

data class SpotifyAlbum(
    val id: String,
    val uri: String,
    val name: String,
    val type: String? = null,
    val artists: List<SpotifyArtist> = emptyList(),
    val images: List<SpotifyImage> = emptyList(),
    val releaseDate: String? = null,
    val totalTracks: Int? = null,
    val tracks: List<SpotifyTrack> = emptyList(),
    /** In the user's library only, see [SpotifyArtist.library]. */
    val library: SpotifyLibraryDates? = null,
)

data class SpotifyTrack(
    val id: String,
    val uri: String,
    val name: String,
    val artists: List<SpotifyArtist>,
    val album: SpotifyAlbum?,
    val durationMs: Long,
    val explicit: Boolean,
    val isrc: String? = null,
    val playable: Boolean? = null,
)

/**
 * An entry of a playlist or of the liked songs. [track] is null for anything that is not a
 * playable Spotify track (episode, local file, removed item); the entry is kept so positions
 * and [uid]s stay aligned with Spotify's.
 */
data class SpotifyTrackItem(
    val uid: String?,
    val uri: String?,
    val addedAt: String?,
    val track: SpotifyTrack?,
)

data class SpotifyPlaylist(
    val id: String,
    val uri: String,
    val name: String,
    val description: String? = null,
    val images: List<SpotifyImage> = emptyList(),
    val ownerId: String? = null,
    val ownerName: String? = null,
    val trackCount: Int? = null,
    /** Whether the signed-in user may add, remove and move entries, or rename it; null where Spotify did not say. */
    val canEditItems: Boolean? = null,
    val canEditDetails: Boolean? = null,
    /** In the list of playlists a track may be added to: whether this one has it already. Null anywhere else. */
    val containsItem: Boolean? = null,
    /** In the user's library only, see [SpotifyArtist.library]. */
    val library: SpotifyLibraryDates? = null,
)

data class SpotifyPlaylistPage(
    val playlist: SpotifyPlaylist,
    val tracks: SpotifyPage<SpotifyTrackItem>,
)

data class SpotifyFolder(
    val uri: String,
    val name: String,
    val childCount: Int,
    val library: SpotifyLibraryDates? = null,
)

sealed interface SpotifyLibraryItem {
    data class Playlist(
        val playlist: SpotifyPlaylist,
    ) : SpotifyLibraryItem

    data class Folder(
        val folder: SpotifyFolder,
    ) : SpotifyLibraryItem
}

data class SpotifyArtistOverview(
    val artist: SpotifyArtist,
    val topTracks: List<SpotifyTrack>,
    val relatedArtists: List<SpotifyArtist>,
    val albums: List<SpotifyAlbum> = emptyList(),
    val singles: List<SpotifyAlbum> = emptyList(),
    val compilations: List<SpotifyAlbum> = emptyList(),
    /** Albums of other artists this one is on. */
    val appearsOn: List<SpotifyAlbum> = emptyList(),
    /** The playlists the artist made and shows on the profile. */
    val playlists: List<SpotifyPlaylist> = emptyList(),
    /** Playlists the artist is on: Spotify's "Featuring" ones first, then the ones listeners found the artist on. */
    val featuredOn: List<SpotifyPlaylist> = emptyList(),
    /** The artist's own text about themselves, as plain text. */
    val biography: String? = null,
    val monthlyListeners: Long? = null,
)

data class SpotifySearchResult(
    val tracks: SpotifyPage<SpotifyTrack>,
    val albums: SpotifyPage<SpotifyAlbum>,
    val artists: SpotifyPage<SpotifyArtist>,
    val playlists: SpotifyPage<SpotifyPlaylist>,
)

/** [partialErrors] lists GraphQL errors Spotify returned alongside the sections that did load. */
/** One of the categories Spotify lets its users browse by ("Pop", "Workout"): a page of rows of its own. */
data class SpotifyBrowseCategory(
    val uri: String,
    val title: String,
)

data class SpotifyHomeFeed(
    val greeting: String?,
    val sections: List<SpotifyHomeSection>,
    val partialErrors: List<String> = emptyList(),
)

data class SpotifyHomeSection(
    val uri: String,
    val title: String?,
    val typename: String,
    val totalCount: Int,
    val items: List<SpotifyHomeItem>,
)

sealed interface SpotifyHomeItem {
    data class Playlist(
        val playlist: SpotifyPlaylist,
        val format: String?,
        val colorHex: String?,
        val madeFor: String?,
    ) : SpotifyHomeItem

    data class Album(
        val album: SpotifyAlbum,
    ) : SpotifyHomeItem

    data class Artist(
        val artist: SpotifyArtist,
    ) : SpotifyHomeItem
}

sealed class SpotifyError(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class NotLoggedIn : SpotifyError("No Spotify session")

    /** Spotify refused the session cookie, or a freshly issued token: the user has to sign in again. */
    class SessionExpired(
        cause: Throwable? = null,
    ) : SpotifyError("Spotify session expired", cause)

    class RateLimited(
        val retryAfterSeconds: Long,
    ) : SpotifyError("Spotify rate limited, retry after ${retryAfterSeconds}s")

    class Offline(
        cause: Throwable,
    ) : SpotifyError("Spotify is unreachable", cause)

    class Unavailable(
        val status: Int,
    ) : SpotifyError("Spotify server error (HTTP $status)")

    class Forbidden(
        operation: String,
    ) : SpotifyError("$operation: forbidden")

    /**
     * Spotify no longer accepts what this client sends or returns something it cannot read. Unlike the others
     * it is Meld that has to change, so each is reported where it is made: see [MeldReports].
     */
    class Changed(
        message: String,
        cause: Throwable? = null,
    ) : SpotifyError(message, cause) {
        init {
            MeldReports.handled(this, "spotify")
        }
    }
}
