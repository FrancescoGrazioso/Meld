package com.meld.spotify.library

import kotlin.random.Random
import com.meld.spotify.SpotifyTrack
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

/** A song the user played, as the listening history has it. */
data class PlayedSong(
    val title: String,
    val artists: List<String>,
    val album: String?,
    val plays: Int,
)

/** A list of tracks Meld made; what [SpotifyCollectionType.MIX] shows. */
data class SpotifyMix(
    val title: String,
    val imageUrl: String?,
    val tracks: List<SpotifyTrack>,
)

/** How the mixes are called, in the user's language. */
class SpotifyMixTitles(
    val unplayedLikes: suspend () -> String = { "Liked on Spotify, not played here" },
    val ofArtist: suspend (artist: String) -> String = { "$it mix" },
)

/** How many of the most played artists are looked up on Spotify: each costs a search and a page. */
private const val MAX_ARTISTS = 6

/** The row of similar artists is about one of the first few, another one each day. */
private const val SUBJECTS = 3

/** A row with fewer cards than this is not worth its place. */
private const val MIN_CARDS = 3

/** How old a release may be and still be new, for someone who was not told of it when it came out. */
private const val NEW_RELEASE_DAYS = 120L

private const val MAX_NEW_RELEASES = 20

/** The newest Spotify likes the mix of songs not played here is drawn from, how many it holds, and how few are not worth a mix. */
private const val LIKES_LOOKED_AT = 300
private const val MIX_SIZE = 50
private const val MIN_LIKES_FOR_A_MIX = 20

/** At most this many mixes by artist, of this many tracks of each artist played and of each one suggested. */
private const val MAX_ARTIST_MIXES = 4
private const val TRACKS_OF_A_PLAYED_ARTIST = 5
private const val SUGGESTED_ARTISTS = 4
private const val TRACKS_OF_A_SUGGESTED_ARTIST = 3

/** Two artists played belong together when one is among the other's related artists, or they share this many. */
private const val SHARED_RELATED = 2

/** An album is half heard with this many of its songs played, at most, and at least this many plays of them. */
private const val SONGS_OF_A_HALF_HEARD_ALBUM = 3
private const val PLAYS_OF_A_HALF_HEARD_ALBUM = 3
private const val MIN_ALBUM_CARDS = 2

/** An artist's page has the newest albums only: this many older ones are looked for by name each time the rows are made. */
private const val ALBUM_LOOKUPS = 4

private const val LIKES_MIX = "likes"
private const val ARTIST_MIX = "artist-"

/** What Spotify said of an artist is kept this long: its related artists and releases change slowly. */
private const val KEEP_MILLIS = DAY_MILLIS

/**
 * Rows of the home screen made from what the user plays in Meld. Spotify's own home feed follows what is
 * played on Spotify, and stands still for someone who listens here; these follow the app's listening
 * history instead, which never leaves the device, and ask Spotify only about the artists it names.
 *
 * The rows: mixes, see [mix]; artists like one the user plays a lot; what the most played artists released
 * lately, followed on Spotify or not; and albums of theirs the user plays a few songs of and has never heard
 * the rest. Each is left out when there is too little for it: a new user has the mix of Spotify likes alone,
 * and without Spotify likes none.
 *
 * [listened] is the history's answer, heaviest first. [findArtist] is Spotify's artist of that name, null
 * when it has none, and [findAlbum] its album of that name by that artist. Nothing here throws a
 * [SpotifyError]: an artist that cannot be read is skipped.
 */
class SpotifyFromListening(
    private val listened: suspend () -> List<ListenedArtist>,
    private val findArtist: suspend (name: String) -> SpotifyArtist?,
    private val artist: suspend (id: String) -> SpotifyArtistOverview,
    private val now: () -> Long,
    private val logger: (String) -> Unit = {},
    /** The songs played in the last months. */
    private val played: suspend () -> List<PlayedSong> = { emptyList() },
    /** The newest of the user's Spotify likes, at most that many. */
    private val likedTracks: suspend (atMost: Int) -> List<SpotifyTrack> = { emptyList() },
    /** Which of those tracks were ever played here, by id. */
    private val playedHere: suspend (tracks: List<SpotifyTrack>) -> Set<String> = { emptySet() },
    private val titles: SpotifyMixTitles = SpotifyMixTitles(),
    private val findAlbum: suspend (name: String, artist: String) -> SpotifyAlbum? = { _, _ -> null },
) {
    private val mutex = Mutex()

    // By artist and album name as compared; an album Spotify does not have is remembered as that.
    private val knownAlbums = HashMap<String, Pair<Long, SpotifyAlbum?>>()

    // By artist name as the history has it; a name Spotify does not know is remembered as that.
    private val known = HashMap<String, Pair<Long, SpotifyArtistOverview?>>()

    suspend fun shelves(): List<SpotifyHomeShelf> {
        val played = listened()
        // Side by side: the home screen waits for these rows only so long.
        val artists = overviews(played)
        val rows =
            listOfNotNull(
                mixes(artists),
                similar(artists, played).takeIf { artists.isNotEmpty() },
                newReleases(artists).takeIf { artists.isNotEmpty() },
                halfHeardAlbums(artists),
            )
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

    /**
     * The mix of that id, as the row of mixes names them, or null when there is nothing to make it of.
     *
     * The mix of Spotify likes is drawn from the newest of them that were never played here: a library
     * brought over from Spotify is mostly that, at first. A mix by artist holds songs of artists the user
     * plays who belong together, and with them songs of artists like them that the user does not play.
     * Either is drawn anew each day and stays the same within it.
     */
    suspend fun mix(id: String): SpotifyMix? =
        try {
            if (id == LIKES_MIX) likesMix() else artistMix(id.removePrefix(ARTIST_MIX))
        } catch (_: SpotifyError) {
            null
        }

    private fun today() = now() / DAY_MILLIS

    private suspend fun likesMix(): SpotifyMix? {
        val liked = likedTracks(LIKES_LOOKED_AT)
        if (liked.isEmpty()) return null
        val heard = playedHere(liked)
        val tracks = liked.filterNot { it.id in heard }.shuffled(Random(today())).take(MIX_SIZE)
        return SpotifyMix(titles.unplayedLikes(), tracks.firstNotNullOfOrNull { it.album?.images?.url(MIX_IMAGE_SIZE) }, tracks)
    }

    private suspend fun artistMix(leadId: String): SpotifyMix? {
        val listened = listened()
        val artists = overviews(listened)
        val group = groupsOf(artists).firstOrNull { it.first().artist.id == leadId } ?: return null
        val heard = listened.mapTo(hashSetOf()) { it.name.comparable() }
        // Who most of the group's artists are related to comes first.
        val suggested =
            group
                .flatMap { it.relatedArtists }
                .filterNot { it.name.comparable() in heard }
                .groupBy { it.id }
                .values
                .sortedByDescending { it.size }
                .take(SUGGESTED_ARTISTS)
                .map { it.first() }
        val theirs =
            coroutineScope {
                suggested
                    .map { artist ->
                        async {
                            try {
                                this@SpotifyFromListening.artist(artist.id).topTracks.take(TRACKS_OF_A_SUGGESTED_ARTIST)
                            } catch (_: SpotifyError) {
                                emptyList()
                            }
                        }
                    }.awaitAll()
                    .flatten()
            }
        val tracks =
            (group.flatMap { it.topTracks.take(TRACKS_OF_A_PLAYED_ARTIST) } + theirs)
                .filter { it.playable != false }
                .distinctBy { it.id }
                .shuffled(Random(today() + leadId.hashCode()))
        val lead = group.first().artist
        return SpotifyMix(titles.ofArtist(lead.name), lead.images.url(MIX_IMAGE_SIZE), tracks)
    }

    private suspend fun overviews(listened: List<ListenedArtist>): List<SpotifyArtistOverview> =
        coroutineScope { listened.take(MAX_ARTISTS).map { async { overview(it.name) } }.awaitAll() }.filterNotNull()

    /**
     * [artists] in groups that belong together, each in the order given: the first of a group, the one played
     * most, leads it. Artists are of one group when one is among the other's related artists, or when
     * they share several, directly or through others of the group.
     */
    private fun groupsOf(artists: List<SpotifyArtistOverview>): List<List<SpotifyArtistOverview>> {
        fun together(
            one: SpotifyArtistOverview,
            other: SpotifyArtistOverview,
        ): Boolean {
            val related = one.relatedArtists.mapTo(hashSetOf()) { it.id }
            return other.artist.id in related || other.relatedArtists.any { it.id == one.artist.id } ||
                other.relatedArtists.count { it.id in related } >= SHARED_RELATED
        }
        val groups = ArrayList<MutableList<SpotifyArtistOverview>>()
        artists.forEach { artist ->
            val joined = groups.filter { group -> group.any { together(it, artist) } }
            when {
                joined.isEmpty() -> {
                    groups += mutableListOf(artist)
                }

                else -> {
                    // An artist related to two groups makes them one.
                    val first = joined.first()
                    joined.drop(1).forEach { other ->
                        first += other
                        groups -= other
                    }
                    first += artist
                }
            }
        }
        return groups.map { group -> group.sortedBy { artists.indexOf(it) } }
    }

    private suspend fun mixes(artists: List<SpotifyArtistOverview>): SpotifyHomeShelf? {
        val entries = ArrayList<SpotifyLibraryEntry>()
        val liked =
            try {
                likedTracks(MIN_LIKES_FOR_A_MIX)
            } catch (_: SpotifyError) {
                emptyList()
            }
        if (liked.size >= MIN_LIKES_FOR_A_MIX) {
            entries += SpotifyLibraryEntry(SpotifyLibraryEntryKind.MIX, LIKES_MIX, titles.unplayedLikes(), imageUrl = liked.firstNotNullOfOrNull { it.album?.images?.url(CARD_IMAGE_SIZE) })
        }
        groupsOf(artists).take(MAX_ARTIST_MIXES).forEach { group ->
            val lead = group.first().artist
            entries +=
                SpotifyLibraryEntry(
                    kind = SpotifyLibraryEntryKind.MIX,
                    id = ARTIST_MIX + lead.id,
                    name = titles.ofArtist(lead.name),
                    // Who else is in it.
                    detail = group.drop(1).joinToString { it.artist.name }.ifEmpty { null },
                    imageUrl = lead.images.url(CARD_IMAGE_SIZE),
                )
        }
        return entries.takeIf { it.isNotEmpty() }?.let { SpotifyHomeShelf(SpotifyHomeShelf.MIXES, null, it) }
    }

    /**
     * Albums of the artists played of which the user plays a few songs, over and over, and never the others.
     * Told from the history by the album's name, which is then looked for among the artist's albums on Spotify:
     * a single or an EP is not something to hear the rest of. The artist's page lists the newest albums only, so
     * one that is not there is looked for by its name, the most played first and a few at a time.
     */
    private suspend fun halfHeardAlbums(artists: List<SpotifyArtistOverview>): SpotifyHomeShelf? {
        if (artists.isEmpty()) return null
        val all = played()
        val songs = all.filter { !it.album.isNullOrBlank() }
        var heardInPart = 0
        var lookups = ALBUM_LOOKUPS
        val entries =
            artists
                .flatMap { overview ->
                    val name = overview.artist.name.comparable()
                    songs
                        .filter { song -> song.artists.any { it.comparable() == name } }
                        .groupBy { it.album!!.comparable() }
                        .filterValues { of -> of.distinctBy { it.title.comparable() }.size <= SONGS_OF_A_HALF_HEARD_ALBUM && of.sumOf { it.plays } >= PLAYS_OF_A_HALF_HEARD_ALBUM }
                        .also { heardInPart += it.size }
                        .map { (album, of) -> HalfHeard(overview, album, of.first().album!!, of.sumOf { it.plays }) }
                }.sortedByDescending { it.plays }
                .mapNotNull { heard ->
                    val listed = heard.artist.albums.firstOrNull { it.type == "album" && it.name.comparable() == heard.album }
                    val found = listed ?: albumByName(heard.name, heard.artist.artist.name) { lookups-- > 0 }
                    found?.toEntry(CARD_IMAGE_SIZE)?.let { entry -> entry.copy(detail = entry.detail ?: heard.artist.artist.name) }
                }.distinctBy { it.key }
        // Numbers only, as above: they tell a history without album names from albums Spotify does not have.
        logger("Albums heard in part: ${all.size} songs played, ${songs.size} with an album, $heardInPart albums played enough, ${entries.size} of them albums on Spotify")
        return entries.takeIf { it.size >= MIN_ALBUM_CARDS }?.let { SpotifyHomeShelf(SpotifyHomeShelf.FINISH_ALBUMS, null, it) }
    }

    private class HalfHeard(
        val artist: SpotifyArtistOverview,
        /** The album's name as compared, and [name] as the history has it. */
        val album: String,
        val name: String,
        val plays: Int,
    )

    /** Spotify's album of that name by that artist, as it was found within the day; asked for only where [mayAsk]. */
    private suspend fun albumByName(
        name: String,
        artist: String,
        mayAsk: () -> Boolean,
    ): SpotifyAlbum? {
        val key = "${artist.comparable()}/${name.comparable()}"
        val at = now()
        mutex.withLock { knownAlbums[key] }?.let { (readAt, found) -> if (at - readAt < KEEP_MILLIS) return found }
        if (!mayAsk()) return null
        val found =
            try {
                findAlbum(name, artist)
            } catch (_: SpotifyError) {
                // Not remembered: asked again the next time the home screen loads.
                return null
            }
        mutex.withLock { knownAlbums[key] = at to found }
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
                .map { (album, artist, _) -> album.toEntry(CARD_IMAGE_SIZE).let { entry -> entry.copy(detail = entry.detail ?: artist) } }
                .distinctBy { it.key }
                .take(MAX_NEW_RELEASES)
        return entries.takeIf { it.size >= MIN_CARDS }?.let { SpotifyHomeShelf(SpotifyHomeShelf.NEW_FROM_LISTENED, null, it) }
    }
}

// A mix is drawn as a card and as the header of its own screen.
private const val MIX_IMAGE_SIZE = 640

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
