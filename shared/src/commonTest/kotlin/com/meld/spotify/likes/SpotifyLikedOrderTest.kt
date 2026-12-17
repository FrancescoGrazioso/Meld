package com.meld.spotify.likes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val DAY = 24L * 60 * 60 * 1000

/** Names say what a song is: y* liked on YouTube only, c* copied from Spotify, a* an anchor, o* the user's own on both. */
private fun data(vararg songs: Pair<String, Long>) =
    SpotifyLikeOrderData(
        dates = songs.toMap(),
        origins =
            songs.associate { (id, _) ->
                id to
                    when (id.first()) {
                        'a' -> LikeOrigin.ANCHOR
                        'o' -> LikeOrigin.OWN
                        'u' -> LikeOrigin.UNKNOWN
                        else -> LikeOrigin.COPIED
                    }
            },
    )

class SpotifyLikedOrderTest {
    @Test
    fun theReportSaysWhereEverySongIsAndNothingOfWhichSongItIs() {
        val recency = listOf("aNew", "yTwo", "yOne", "cOld", "cNew", "kept", "oOwn", "yLast")
        val known = data("aNew" to 99 * DAY, "cOld" to 40 * DAY, "cNew" to 90 * DAY, "oOwn" to 10 * DAY)
        val held = mapOf("kept" to 97 * DAY)
        val report =
            likedOrderReport(
                recency = recency,
                data = known.copy(dates = known.dates + ("gone" to DAY)),
                held = held,
                now = 100 * DAY,
                firstImportAt = 95 * DAY,
                appVersion = "1.0.2",
                state =
                    LikedOrderState(
                        tracks = 9,
                        waiting = 1,
                        withoutSong = 2,
                        withoutDate = 0,
                        syncedAt = 0,
                        push = false,
                        pull = true,
                        toYouTube = true,
                    ),
            )
        val lines = report.lines()
        assertEquals("app=1.0.2 firstImportDaysAgo=5 spotifyInUse=false", lines[1])
        assertEquals("tracks=9 waiting=1 withoutSong=2 withoutDate=0 syncedDaysAgo=- push=false pull=true toYouTube=true", lines[2])
        assertEquals("songs=8 dated=4 held=1 copied=2 anchor=1 own=1 unknown=0 datedNotListed=1", lines[3])
        assertEquals("shownTop=" + orderLikes(recency, known.withHeld(held)).joinToString(" ") { recency.indexOf(it).toString() }, lines[4])
        assertEquals("a1 .2 c60 c10 h3 o90 .1", lines[5])
        recency.forEach { id -> assertEquals(false, id in report, id) }
    }

    @Test
    fun nothingFromSpotifyLeavesTheListAsItIs() {
        val recency = listOf("y1", "y2")
        assertSame(recency, orderLikes(recency, SpotifyLikeOrderData()))
        // Dates of songs that are not liked any more, and likes that are all the user's own.
        assertSame(recency, orderLikes(recency, data("c9" to 9L)))
        val own = listOf("a2", "y1", "o1", "a1")
        assertSame(own, orderLikes(own, data("a2" to 200L, "o1" to 5L, "a1" to 100L)))
    }

    @Test
    fun aLibraryCopiedInBulkGoesUnderTheLikesTheUserMadeOnYouTube() {
        // The report: likes on Spotify for years, then likes on YouTube Music, then Meld copies the Spotify
        // ones over, which YouTube lists on top, in whatever order they were sent.
        val recency = listOf("c2", "c3", "c1", "y3", "y2", "y1")
        val ordered = orderLikes(recency, data("c1" to 100L, "c2" to 200L, "c3" to 300L))
        assertEquals(listOf("y3", "y2", "y1", "c3", "c2", "c1"), ordered)
    }

    @Test
    fun copiesArePlacedAgainstTheLikesThatHaveADate() {
        // Since the bulk copy the user liked a3 and a2 in Meld, with a YouTube-only like between them and one after.
        val recency = listOf("y9", "a3", "y8", "a2", "c5", "c1", "c4", "y1")
        val dates = data("a3" to 900L, "a2" to 800L, "c5" to 850L, "c1" to 100L, "c4" to 400L)
        // c5 is newer than a2: right above it, under the undated y8 that YouTube lists above a2.
        assertEquals(listOf("y9", "a3", "y8", "c5", "a2", "y1", "c4", "c1"), orderLikes(recency, dates))
    }

    @Test
    fun aLikeOfTheUsersOwnKeepsItsPlaceWhateverSpotifySaysOfIt() {
        // o1 was liked on Spotify long ago and on YouTube last week: it stays where YouTube has it.
        val recency = listOf("a2", "o1", "a1", "c1")
        assertEquals(listOf("a2", "o1", "a1", "c1"), orderLikes(recency, data("a2" to 900L, "o1" to 10L, "a1" to 800L, "c1" to 100L)))
    }

    @Test
    fun anAnchorDatedAgainstTheListDoesNotReorderTheUsersLikes() {
        // a1's date says it is newer than a2 above it; the copies are placed as if it were a2's.
        val recency = listOf("a2", "a1", "c9", "c3")
        assertEquals(listOf("c9", "a2", "a1", "c3"), orderLikes(recency, data("a2" to 500L, "a1" to 700L, "c9" to 600L, "c3" to 300L)))
    }

    @Test
    fun likesOfAnUnknownOriginAreTakenForCopiesAndTiesKeepTheListsOrder() {
        val recency = listOf("u1", "y1", "u3", "u2")
        assertEquals(listOf("y1", "u3", "u1", "u2"), orderLikes(recency, data("u1" to 5L, "u2" to 5L, "u3" to 7L)))
    }

    /** [matchedAfter] is how long after the like this device matched the track, null when it has no match on record. */
    private fun like(
        id: String,
        likedAt: Long,
        matchedAfter: Long?,
    ) = UnresolvedLike(id, likedAt, matchedAfter?.let { likedAt + it })

    private fun origins(
        recency: List<String>,
        likes: List<UnresolvedLike>,
        copied: Set<String> = emptySet(),
    ) = resolveLikeOrigins(recency, likes, likes.mapTo(hashSetOf()) { it.youtubeId } + copied, copied, estimateFirstImport(likes))

    @Test
    fun theOriginOfOldLikesIsToldFromTheDayMeldCameAndTheShapeOfTheList() {
        // Newest first: two likes made in Meld, a YouTube-only like, a library of twelve brought in on day 900 in a
        // scrambled order, then what YouTube had before: its own likes, one of them also liked on Spotify once.
        val pushed = listOf(like("p2", 1_000 * DAY, 0), like("p1", 990 * DAY, -3 * DAY))
        val bulk = (1..12).map { like("b$it", it * DAY, (900 - it) * DAY) }.shuffled(kotlin.random.Random(7))
        val before = like("d1", 50 * DAY, 850 * DAY)
        val recency = listOf("p2", "y9", "p1") + bulk.map { it.youtubeId } + listOf("y2", "d1", "y1")

        assertEquals(900 * DAY, estimateFirstImport(pushed + bulk + before))
        val origins = origins(recency, pushed + bulk + before)

        assertEquals(LikeOrigin.ANCHOR, origins["p2"])
        // Right above the library with nothing between: still a like of its own, not part of it.
        assertEquals(LikeOrigin.ANCHOR, origins["p1"])
        assertEquals(List(12) { LikeOrigin.COPIED }, (1..12).map { origins["b$it"] })
        assertEquals(LikeOrigin.OWN, origins["d1"])

        // And the list they give: the user's likes as YouTube has them, the library under them by date.
        val data = SpotifyLikeOrderData((pushed + bulk + before).associate { it.youtubeId to it.likedAt }, origins)
        assertEquals(listOf("p2", "y9", "p1", "y2", "d1", "y1") + (12 downTo 1).map { "b$it" }, orderLikes(recency, data))
    }

    @Test
    fun aDeviceThatLearnsOfLikesLateDoesNotTakeThemForCopies() {
        // The same account on a computer opened once a month: the library was matched there on day 905, and the
        // likes made on the phone since were each matched weeks after they were made. The list is YouTube's, the same.
        val sincePhone = (1..12).map { like("p$it", (940 + it) * DAY, 30 * DAY) }.reversed()
        val bulk = (1..12).map { like("b$it", it * DAY, (905 - it) * DAY) }.reversed()
        val recency = sincePhone.take(6).map { it.youtubeId } + "y9" + sincePhone.drop(6).map { it.youtubeId } + bulk.map { it.youtubeId } + "y1"

        val origins = origins(recency, sincePhone + bulk)

        assertEquals(setOf(LikeOrigin.ANCHOR), sincePhone.map { origins[it.youtubeId] }.toSet())
        assertEquals(setOf(LikeOrigin.COPIED), bulk.map { origins[it.youtubeId] }.toSet())
        val data = SpotifyLikeOrderData((sincePhone + bulk).associate { it.youtubeId to it.likedAt }, origins)
        // Nothing moves above the likes made since; the like YouTube had before the library stays above it.
        assertEquals(recency.filterNot { it.startsWith("b") } + bulk.map { it.youtubeId }, orderLikes(recency, data))
    }

    @Test
    fun aLibraryAnotherDeviceCopiedIsToldByItsRowAndItsDates() {
        // A fresh installation: every song is liked on YouTube already, the library copied by the phone among them.
        // This device noted the day it first read Spotify; nothing is known to be a copy of its own.
        val bulk = (1..12).map { like("b$it", it * DAY, null) }.reversed()
        val since = listOf(like("p2", 999 * DAY, null), like("p1", 998 * DAY, null))
        val recency = listOf("p2", "y9", "p1") + bulk.map { it.youtubeId } + listOf("y1")
        val origins = resolveLikeOrigins(recency, since + bulk, (since + bulk).mapTo(hashSetOf()) { it.youtubeId }, emptySet(), 1_000 * DAY)
        assertEquals(setOf(LikeOrigin.ANCHOR), since.map { origins[it.youtubeId] }.toSet())
        assertEquals(setOf(LikeOrigin.COPIED), bulk.map { origins[it.youtubeId] }.toSet())
    }

    @Test
    fun withoutALibraryBroughtInEveryLikeIsAnAnchorAndWhatIsNotInTheListWaits() {
        // Nothing was ever matched long after it was liked: nothing was copied.
        val likes = listOf(like("n2", 500 * DAY, DAY), like("n1", 400 * DAY, 0), like("m1", 20 * DAY, null), like("gone", 1, 0))
        assertEquals(null, estimateFirstImport(likes))
        val origins = origins(listOf("n2", "y1", "n1", "m1"), likes)
        assertEquals(mapOf("n2" to LikeOrigin.ANCHOR, "n1" to LikeOrigin.ANCHOR, "m1" to LikeOrigin.ANCHOR), origins)
    }

    /**
     * The report of 0.9.6: a new installation on an account whose YouTube Music likes hold a Spotify library
     * that an old version brought in, in the order it was sent. Every [strayEvery]th of its songs has no date
     * here, the old version having matched the track to another video than is matched today.
     */
    private fun libraryBroughtInByAnOldVersion(
        size: Int,
        strayEvery: Int,
    ): Triple<List<String>, List<UnresolvedLike>, List<String>> {
        val sent = (1..size).shuffled(kotlin.random.Random(11))
        val likes = sent.filter { it % strayEvery != 0 }.map { like("b$it", it * DAY, null) }
        val strays = sent.filter { it % strayEvery == 0 }.map { "s$it" }
        return Triple(sent.map { if (it % strayEvery == 0) "s$it" else "b$it" }, likes, strays)
    }

    @Test
    fun aLibraryAnOldVersionBroughtInIsOneLibraryThoughSongsWithoutADateCutItUp() {
        val (block, old, strays) = libraryBroughtInByAnOldVersion(size = 240, strayEvery = 7)
        // Liked in Meld this week, then the library, then what YouTube Music had before it.
        val recent = (1..5).map { like("p$it", (2_000 - it) * DAY, null) }
        val before = listOf("y3", "y2", "y1")
        val recency = recent.map { it.youtubeId } + block + before
        val likes = recent + old
        val origins = resolveLikeOrigins(recency, likes, likes.mapTo(hashSetOf()) { it.youtubeId }, emptySet(), 2_000 * DAY)

        assertEquals(setOf(LikeOrigin.ANCHOR), recent.map { origins[it.youtubeId] }.toSet())
        // Not one of them taken for a like the user made on YouTube Music, though no row of them is long.
        assertEquals(setOf(LikeOrigin.COPIED), old.map { origins[it.youtubeId] }.toSet())

        val shown = orderLikes(recency, SpotifyLikeOrderData(likes.associate { it.youtubeId to it.likedAt }, origins))
        val byDate = old.sortedByDescending { it.likedAt }.map { it.youtubeId }
        // The likes of this week, the library in Spotify's order, and under it what came with it and has no date.
        assertEquals(recent.map { it.youtubeId }, shown.take(5))
        assertEquals(byDate, shown.filter { it.startsWith("b") })
        assertEquals(strays.size, shown.count { it.startsWith("s") })
        // What YouTube Music had before stays where upstream's rule puts it: above the library, as before.
        assertEquals(before, shown.filter { it.startsWith("y") })
        assertTrue(shown.indexOf("y1") < shown.indexOf(byDate.first()))
        // The few at the library's edges cannot be told from a like made beside it and stay where they are.
        val left = strays.filter { shown.indexOf(it) < shown.indexOf(byDate.last()) }
        assertTrue(left.size <= 2, "left above: $left")
        assertEquals(strays - left.toSet(), shown.takeLast(strays.size - left.size).sortedBy { strays.indexOf(it) })
    }

    @Test
    fun theLikesOfAUserOfYouTubeMusicUnderALibraryStayTheirOwn() {
        // Years of likes on YouTube Music, one in four also liked on Spotify at some time: never most of them.
        val (block, old, _) = libraryBroughtInByAnOldVersion(size = 60, strayEvery = 9)
        val tail = (1..80).map { if (it % 4 == 0) "d$it" else "y$it" }
        val own = tail.filter { it.startsWith("d") }.map { like(it, 10 * DAY, null) }
        val recency = block + tail
        val likes = old + own
        val origins = resolveLikeOrigins(recency, likes, likes.mapTo(hashSetOf()) { it.youtubeId }, emptySet(), 2_000 * DAY)
        assertEquals(setOf(LikeOrigin.COPIED), old.map { origins[it.youtubeId] }.toSet())
        assertEquals(setOf(LikeOrigin.OWN), own.map { origins[it.youtubeId] }.toSet())
        // And the order of everything the user liked there is the list's.
        val shown = orderLikes(recency, SpotifyLikeOrderData(likes.associate { it.youtubeId to it.likedAt }, origins))
        assertEquals(tail, shown.filter { it.startsWith("y") || it.startsWith("d") })
    }

    @Test
    fun forSomeoneWhoWasOnSpotifyTheOlderLikesOnYouTubeGoByDateAndTheUndatedOnesLast() {
        // The report of 0.9.7: likes on Spotify up to last week; a library an old version brought in, oldest like on
        // top as that version sent them, every seventh song without a date here; and under it years of likes on
        // YouTube Music, four in ten of them liked on Spotify too at one time or another.
        val block = (1..240).map { if (it % 7 == 0) "s$it" else "b$it" }
        val tail = (1..90).map { if (it % 5 < 2) "d$it" else "y$it" }
        val recency = listOf("p1", "n1") + block + tail
        val dates =
            mapOf("p1" to 250 * DAY) +
                block.filter { it.startsWith("b") }.associateWith { it.drop(1).toLong() * DAY } +
                tail.filter { it.startsWith("d") }.associateWith { (it.drop(1).toLong() * 37 % 230 + 1) * DAY }
        val origins =
            dates.keys.associateWith {
                when (it.first()) {
                    'p' -> LikeOrigin.ANCHOR
                    'd' -> LikeOrigin.OWN
                    else -> LikeOrigin.COPIED
                }
            }
        assertTrue(spotifyWasInUse(dates.values, cameAt = 250 * DAY))

        val shown = orderLikes(recency, SpotifyLikeOrderData(dates, origins, spotifyInUse = true))
        // What was liked since Meld came stays on top, with or without a date.
        assertEquals(listOf("p1", "n1"), shown.take(2))
        // Then every song Spotify has a date for, the library and the older likes on YouTube alike, newest first.
        val dated = shown.drop(2).takeWhile { it in dates }
        assertEquals(dates.size - 1, dated.size)
        assertEquals(dated.map { dates.getValue(it) }.sortedDescending(), dated.map { dates.getValue(it) })
        // And last the songs nobody has a date for, in the list's own order.
        assertEquals((block + tail).filter { it !in dates }, shown.drop(2 + dated.size))

        // Someone who had left Spotify long before: the same list, and the likes on YouTube stay above the library.
        val asBefore = orderLikes(recency, SpotifyLikeOrderData(dates, origins))
        assertEquals(tail, asBefore.filter { it.startsWith("y") || it.startsWith("d") })
        assertTrue(asBefore.indexOf(tail.last()) < asBefore.indexOf("b1"))
    }

    @Test
    fun spotifyWasInUseWhenSomethingWasLikedThereInTheMonthsBeforeMeldCame() {
        val cameAt = 1_000 * DAY
        assertTrue(spotifyWasInUse(listOf(100 * DAY, 991 * DAY), cameAt))
        // The last like on Spotify half a year before: YouTube Music was where the user liked songs by then.
        assertEquals(false, spotifyWasInUse(listOf(100 * DAY, 800 * DAY), cameAt))
        // What was liked since Meld came says nothing of before, and neither does a day that is not known.
        assertEquals(false, spotifyWasInUse(listOf(100 * DAY, 1_200 * DAY), cameAt))
        assertEquals(false, spotifyWasInUse(listOf(991 * DAY), 0))
    }

    @Test
    fun theLibraryEndsAtItsLowestRowOrItsLowestCopy() {
        val copies = (1..12).map { "c$it" }
        // A row of ten or more, then a few copies that came on their own among the user's likes.
        assertEquals(12, libraryEnd(listOf("y1") + copies + listOf("y2", "c20", "y3")) { it.startsWith("c") })
        assertEquals(3, libraryEnd(listOf("y1", "c1", "y2", "c2", "y3")) { it.startsWith("c") })
        assertEquals(Int.MAX_VALUE, libraryEnd(listOf("y1", "y2")) { it.startsWith("c") })
    }

    @Test
    fun aLikeMadeBetweenTwoRunsOfCopiesIsNotAStray() {
        // A device opened now and then: twelve likes made on Spotify copied in one go, a like made on YouTube Music
        // alone, and a month later twelve more. Every copy above that like is newer than every copy below it.
        val earlier = (1..12).map { "c$it" }
        val later = (13..24).map { "c$it" }
        val dates = (earlier + later).associateWith { it.drop(1).toLong() * DAY }
        val recency = later.shuffled(kotlin.random.Random(3)) + "y1" + earlier.shuffled(kotlin.random.Random(4))
        assertEquals(emptySet(), straysAmongCopies(recency, dates) { it in dates })
        val shown = orderLikes(recency, SpotifyLikeOrderData(dates, dates.keys.associateWith { LikeOrigin.COPIED }))
        // The like stays above everything that was copied before it; nothing is put under the copies.
        assertEquals("c1", shown.last())
        assertTrue(shown.indexOf("y1") < shown.indexOf("c12"))

        // Within one run the dates above and below are mixed: that one is a stray.
        val oneRun = (earlier + later).shuffled(kotlin.random.Random(5))
        val withStray = oneRun.take(12) + "s1" + oneRun.drop(12)
        assertEquals(setOf(12), straysAmongCopies(withStray, dates) { it in dates })
        assertEquals("s1", orderLikes(withStray, SpotifyLikeOrderData(dates, dates.keys.associateWith { LikeOrigin.COPIED })).last())

        // A long stretch without a date is not what a library leaves behind, and neither is one beside a like of the user's.
        val manyUndated = oneRun.take(12) + listOf("y1", "y2", "y3", "y4") + oneRun.drop(12)
        assertEquals(emptySet(), straysAmongCopies(manyUndated, dates) { it in dates })
        val besideAnAnchor = oneRun.take(12) + listOf("y1", "a1") + oneRun.drop(12)
        assertEquals(emptySet(), straysAmongCopies(besideAnAnchor, dates + ("a1" to 30 * DAY)) { it in dates })
    }

    @Test
    fun aSmallLibraryIsMarkedByTheCopiesThisDeviceMade() {
        // Three old likes copied by this device, known as such; an older like of a song YouTube had under them.
        val unknown = listOf(like("d1", 5 * DAY, 900 * DAY))
        val origins = resolveLikeOrigins(listOf("c3", "c2", "c1", "y1", "d1"), unknown, setOf("c1", "c2", "c3", "d1"), setOf("c1", "c2", "c3"), 905 * DAY)
        assertEquals(mapOf("d1" to LikeOrigin.OWN), origins)
    }
}
