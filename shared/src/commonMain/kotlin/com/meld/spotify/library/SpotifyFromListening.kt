package com.meld.spotify.library

import com.meld.spotify.SpotifyAlbum
import com.meld.spotify.SpotifyArtist
import com.meld.spotify.SpotifyArtistOverview
import com.meld.spotify.SpotifyError
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** An artist the user plays, as the app's own listening history tells; [weight] is how much, recent plays counting more. */
data class ListenedArtist(
    val name: String,
    val weight: Double,
)

private const val DAY_MILLIS = 24L * 60 * 60 * 1000

/** A play of the last two weeks counts this many times one of the months before. */
private const val RECENT_FACTOR = 3

/** Less listening than this, in the longer window, is not a taste yet: a song or two played once. */
private const val MIN_LISTENED_MILLIS = 10L * 60 * 1000

/**
 * The artists the user plays most, heaviest first, from the time listened to each in two windows that both
 * end now: [recent] (two weeks) and [longer] (three months, the recent ones included). Who was played a lot
 * lately comes before who was played as much over the whole time, and an artist heard for a few minutes is
 * left out.
 */
internal fun rankListenedArtists(
    recent: Map<String, Long>,
    longer: Map<String, Long>,
): List<ListenedArtist> =
    longer
        .filter { (name, millis) -> name.isNotBlank() && millis >= MIN_LISTENED_MILLIS }
        .map { (name, millis) -> ListenedArtist(name, millis.toDouble() + RECENT_FACTOR * (recent[name] ?: 0L)) }
        .sortedWith(compareByDescending<ListenedArtist> { it.weight }.thenBy { it.name })

/** How many of the most played artists are looked up on Spotify: each costs a search and a page. */
private const val MAX_ARTISTS = 6

/** The row of similar artists is about one of the first few, another one each day. */
private const val SUBJECTS = 3

/** A row with fewer cards than this is not worth its place. */
private const val MIN_CARDS = 3

/** How old a release may be and still be new, for someone who was not told of it when it came out. */
private const val NEW_RELEASE_DAYS = 120L

private const val MAX_NEW_RELEASES = 20

/** What Spotify said of an artist is kept this long: its related artists and releases change slowly. */
private const val KEEP_MILLIS = DAY_MILLIS

/**
 * Rows of the home screen made from what the user plays in Meld. Spotify's own home feed follows what is
 * played on Spotify, and stands still for someone who listens here; these follow the app's listening
 * history instead, which never leaves the device, and ask Spotify only about the artists it names.
 *
 * Two rows: artists like one the user plays a lot, and what the most played artists released lately,
 * followed on Spotify or not. Either is left out when there is too little for it, so a new user has none.
 *
 * [listened] is the history's answer, heaviest first. [findArtist] is Spotify's artist of that name, null
 * when it has none. Nothing here throws a [SpotifyError]: an artist that cannot be read is skipped.
 */
class SpotifyFromListening(
    private val listened: suspend () -> List<ListenedArtist>,
    private val findArtist: suspend (name: String) -> SpotifyArtist?,
    private val artist: suspend (id: String) -> SpotifyArtistOverview,
    private val now: () -> Long,
    private val logger: (String) -> Unit = {},
) {
    private val mutex = Mutex()

    // By artist name as the history has it; a name Spotify does not know is remembered as that.
    private val known = HashMap<String, Pair<Long, SpotifyArtistOverview?>>()

    suspend fun shelves(): List<SpotifyHomeShelf> {
        val played = listened()
        // Side by side: the home screen waits for these rows only so long.
        val artists = coroutineScope { played.take(MAX_ARTISTS).map { async { overview(it.name) } }.awaitAll() }.filterNotNull()
        val rows = if (artists.isEmpty()) emptyList() else listOfNotNull(similar(artists, played), newReleases(artists))
        // Numbers only: who is played is the user's own business, in a log as anywhere.
        logger("From listening: ${played.size} artists played, ${artists.size} found on Spotify, rows ${rows.map { "${it.key}=${it.entries.size}" }}")
        return rows
    }

    private suspend fun overview(name: String): SpotifyArtistOverview? {
        val at = now()
        mutex.withLock { known[name] }?.let { (readAt, found) -> if (at - readAt < KEEP_MILLIS) return found }
        val found =
            try {
                findArtist(name)?.let { artist(it.id) }
            } catch (_: SpotifyError) {
                // Not remembered: asked again the next time the home screen loads.
                return null
            }
        mutex.withLock { known[name] = at to found }
        return found
    }

    private fun similar(
        artists: List<SpotifyArtistOverview>,
        played: List<ListenedArtist>,
    ): SpotifyHomeShelf? {
        // Someone the user already plays is not a suggestion.
        val heard = played.mapTo(hashSetOf()) { it.name.comparable() }
        val day = (now() / DAY_MILLIS).toInt()
        val candidates = artists.take(SUBJECTS)
        // The day's artist first, then the others: one of them may have nobody to suggest.
        return candidates.indices.firstNotNullOfOrNull { step ->
            val subject = candidates[(day + step).mod(candidates.size)]
            val entries =
                subject.relatedArtists
                    .filterNot { it.name.comparable() in heard }
                    .map(SpotifyArtist::toEntry)
                    .distinctBy { it.key }
            entries.takeIf { it.size >= MIN_CARDS }?.let { SpotifyHomeShelf(SpotifyHomeShelf.LIKE_LISTENED, null, it, subject = subject.artist.name) }
        }
    }

    private fun newReleases(artists: List<SpotifyArtistOverview>): SpotifyHomeShelf? {
        val since = now() - NEW_RELEASE_DAYS * DAY_MILLIS
        val entries =
            artists
                .flatMap { overview -> overview.albums.map { it to overview.artist.name } }
                .mapNotNull { (album, artist) -> album.releasedAt()?.takeIf { it >= since }?.let { Triple(album, artist, it) } }
                .sortedByDescending { it.third }
                .map { (album, artist, _) -> album.toEntry().let { entry -> entry.copy(detail = entry.detail ?: artist) } }
                .distinctBy { it.key }
                .take(MAX_NEW_RELEASES)
        return entries.takeIf { it.size >= MIN_CARDS }?.let { SpotifyHomeShelf(SpotifyHomeShelf.NEW_FROM_LISTENED, null, it) }
    }
}

private val NOT_A_LETTER = Regex("""[^\p{L}\p{N}]+""")

/** A name as it is compared: Spotify and YouTube Music write the same artist with other capitals and signs. */
internal fun String.comparable(): String = lowercase().replace(NOT_A_LETTER, "")

private val ISO_DAY = Regex("""^(\d{4})-(\d{2})-(\d{2})""")

/**
 * When the album came out, in epoch milliseconds, or null when Spotify gives only the year: a year does not
 * tell a release of last month from one of last winter.
 */
internal fun SpotifyAlbum.releasedAt(): Long? {
    val (year, month, day) = ISO_DAY.find(releaseDate.orEmpty())?.destructured ?: return null
    return daysSinceEpoch(year.toInt(), month.toInt(), day.toInt()) * DAY_MILLIS
}

/** Days from 1970-01-01 to a date of the Gregorian calendar. */
private fun daysSinceEpoch(
    year: Int,
    month: Int,
    day: Int,
): Long {
    val y = if (month <= 2) year - 1 else year
    val era = (if (y >= 0) y else y - 399) / 400
    val yearOfEra = y - era * 400
    val dayOfYear = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
    val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
    return era * 146097L + dayOfEra - 719468L
}
