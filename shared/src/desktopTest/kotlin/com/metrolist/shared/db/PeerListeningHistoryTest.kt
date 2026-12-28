package com.metrolist.shared.db

import com.meld.history.EstimatedHistoryCandidate
import com.meld.history.EstimatedHistoryDeletion
import com.meld.history.PEER_LOCAL_SOURCE
import com.meld.history.PeerListeningSnapshot
import com.meld.history.estimatedHistoryDeletions
import com.meld.history.materializePeerHistory
import com.meld.history.nativeListeningTracks
import com.meld.history.peerListeningDeletions
import com.meld.history.recordPeerHistoryDeletions
import com.meld.history.registerListeningOrigins
import com.meld.history.uniqueEstimatedHistoryMatch
import com.metrolist.shared.model.HistorySortMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeerListeningHistoryTest {
    @BeforeTest
    fun setup() {
        Settings.replaceSharedForTest(Settings(MapSettings()))
    }

    @AfterTest
    fun teardown() {
        Settings.replaceSharedForTest(null)
    }

    private fun song(id: String) = SongItem(id, id, null, emptyList(), null)

    private suspend fun MusicDatabase.snapshot(deviceId: String): PeerListeningSnapshot =
        withDatabaseTransaction {
            val rows = dao().historyRows()
            val origins = registerListeningOrigins(rows.map { it.event }, deviceId)
            PeerListeningSnapshot(deviceId, 1, nativeListeningTracks(rows, origins), peerListeningDeletions(), estimatedHistoryDeletions())
        }

    private suspend fun MusicDatabase.removePlay(id: Long, deviceId: String) =
        withDatabaseTransaction {
            recordPeerHistoryDeletions(setOf(id), deviceId)
            dao().deleteHistoryIds(listOf(id))
        }

    @Test
    fun distinctPlaysAtTheSameTimestampKeepTheirIdentifiersAndDeletionOnlyMatchesOne() = runBlocking {
        val dir = Files.createTempDirectory("meld-peer-history-test").toFile()
        val phone = getDesktopDatabaseBuilder(dir.resolve("phone.db")).build()
        val desktop = getDesktopDatabaseBuilder(dir.resolve("desktop.db")).build()
        try {
            val time = 10_000L
            val phoneId = assertNotNull(phone.recordHistoryPlay(song("track"), time, playTimeMs = 20_000L, utcOffsetMinutes = 0))
            assertNotNull(desktop.recordHistoryPlay(song("track"), time, playTimeMs = 30_000L, utcOffsetMinutes = 0))
            val phoneSnapshot = phone.snapshot("phone")
            val desktopSnapshot = desktop.snapshot("desktop")
            val phoneOrigin = phoneSnapshot.tracks.single().localPlays.single().occurrenceId
            assertNotNull(phoneOrigin)
            assertTrue(phoneOrigin != desktopSnapshot.tracks.single().localPlays.single().occurrenceId)

            assertTrue(phone.materializePeerHistory(listOf(desktopSnapshot), true, "phone"))
            assertTrue(desktop.materializePeerHistory(listOf(phoneSnapshot, phoneSnapshot), true, "desktop"))
            for (db in listOf(phone, desktop)) {
                assertEquals(listOf(20_000L, 30_000L), db.history().mapNotNull { it.playTimeMs }.sorted())
                assertEquals(listOf(time, time), db.history().map { it.playedAt })
                val stats = db.historySongStatistics(0, Long.MAX_VALUE, catalogArtistIds = true).single()
                assertEquals(2, stats.playCount)
                assertEquals(50_000L, stats.playTimeMs)
            }
            assertFalse(desktop.materializePeerHistory(listOf(phoneSnapshot), true, "desktop"))
            assertEquals(1, desktop.snapshot("desktop").tracks.single().localPlays.size)

            val mirror = desktop.history().single { it.source == PEER_LOCAL_SOURCE }
            desktop.removePlay(mirror.id, "desktop")
            val deletion = desktop.snapshot("desktop").deletions.single()
            assertEquals(phoneOrigin, deletion.occurrenceId)
            assertTrue(phone.materializePeerHistory(listOf(desktop.snapshot("desktop")), true, "phone"))
            assertTrue(phone.history().none { it.id == phoneId })
            assertEquals(30_000L, phone.history().single().playTimeMs)
            desktop.materializePeerHistory(listOf(phoneSnapshot), true, "desktop")
            assertEquals(30_000L, desktop.history().single().playTimeMs)
            assertFalse(desktop.materializePeerHistory(listOf(phoneSnapshot), true, "desktop"))

            assertTrue(phone.materializePeerHistory(emptyList(), false, "phone"))
            assertTrue(phone.history().isEmpty())
            desktop.materializePeerHistory(emptyList(), false, "desktop")
            assertEquals(30_000L, desktop.history().single().playTimeMs)
        } finally {
            phone.close()
            desktop.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun estimatedDeletionMatchesUniqueNeighborsButDoesNotGuessWhenSequenceRepeats() = runBlocking {
        val dir = Files.createTempDirectory("meld-peer-order-test").toFile()
        val phone = getDesktopDatabaseBuilder(dir.resolve("phone.db")).build()
        val desktop = getDesktopDatabaseBuilder(dir.resolve("desktop.db")).build()
        val ambiguous = getDesktopDatabaseBuilder(dir.resolve("ambiguous.db")).build()
        try {
            val date = 86_400_000L * 20_000
            suspend fun MusicDatabase.populate(ids: List<String>) {
                ids.forEachIndexed { index, id ->
                    recordHistoryPlay(
                        song(id), date, source = "YOUTUBE", remoteDateLabel = "2024-10-04",
                        remoteOrder = index + 1, utcOffsetMinutes = 0,
                    )
                }
            }
            phone.populate(listOf("a", "b", "c"))
            desktop.populate(listOf("a", "b", "c"))
            ambiguous.populate(listOf("a", "b", "c", "a", "b", "c"))
            val original = phone.snapshot("phone")
            phone.removePlay(phone.history().single { it.songId == "b" }.id, "phone")
            val deleted = phone.snapshot("phone")
            val deletion = deleted.estimatedDeletions.single()
            assertEquals("a", deletion.beforeSongId)
            assertEquals("c", deletion.afterSongId)
            assertTrue(desktop.materializePeerHistory(listOf(deleted), true, "desktop"))
            assertEquals(setOf("a", "c"), desktop.history().map { it.songId }.toSet())
            assertFalse(desktop.materializePeerHistory(listOf(original), true, "desktop"))
            assertEquals(setOf("a", "c"), desktop.history().map { it.songId }.toSet())

            ambiguous.materializePeerHistory(listOf(deleted), true, "ambiguous")
            assertEquals(2, ambiguous.history().count { it.songId == "b" })
            assertEquals(6, ambiguous.history().size)
        } finally {
            phone.close()
            desktop.close()
            ambiguous.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun synchronizedHistorySearchFiltersRowsInsteadOfOnlyTheirMetadata() = runBlocking {
        Settings.shared.deviceConnectEnabled = true
        Settings.shared.deviceConnectHistorySyncEnabled = true
        Settings.shared.ytmSync = false
        val dir = Files.createTempDirectory("meld-peer-search-test").toFile()
        val db = getDesktopDatabaseBuilder(dir.resolve("history.db")).build()
        try {
            val match = assertNotNull(db.recordHistoryPlay(song("crush"), 10_000L))
            assertNotNull(db.recordHistoryPlay(song("other"), 20_000L))
            assertNotNull(db.recordHistoryPlay(song("another"), 30_000L))
            val results = db.visibleHistoryPage(100, 0, "crush", HistorySortMode.DATE_LISTENED, SortDirection.DESCENDING)
            assertEquals(listOf(match), results.map { it.id })
            assertEquals("crush", results.single().title)
            assertEquals(setOf(match), db.visibleHistoryIds("crush"))
            assertTrue(db.visibleHistoryPage(100, 0, "missing", HistorySortMode.DATE_LISTENED, SortDirection.DESCENDING).isEmpty())
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun tokenMatchWinsAndSequenceMatchingRequiresAnUnambiguousDateAndOrder() {
        val deletion = EstimatedHistoryDeletion("d".repeat(32), "b", 20, "a", "c", "f".repeat(32))
        val first = EstimatedHistoryCandidate(2, "b", 20, 2, null)
        val matchingToken = EstimatedHistoryCandidate(5, "b", 20, 5, "f".repeat(32))
        val candidates = listOf(
            EstimatedHistoryCandidate(1, "a", 20, 1, null), first,
            EstimatedHistoryCandidate(3, "c", 20, 3, null),
            EstimatedHistoryCandidate(4, "a", 20, 4, null), matchingToken,
            EstimatedHistoryCandidate(6, "c", 20, 6, null),
        )
        assertEquals(matchingToken, uniqueEstimatedHistoryMatch(deletion, candidates))
        assertNull(uniqueEstimatedHistoryMatch(deletion.copy(tokenDigest = null), candidates))
        assertEquals(first, uniqueEstimatedHistoryMatch(deletion.copy(tokenDigest = null), candidates.take(3)))
        assertEquals(matchingToken, uniqueEstimatedHistoryMatch(deletion.copy(day = 21), candidates))
        assertNull(uniqueEstimatedHistoryMatch(deletion.copy(day = 21, tokenDigest = null), candidates))
        assertNull(uniqueEstimatedHistoryMatch(deletion.copy(tokenDigest = null), candidates.take(3).map { it.copy(order = 0) }))
    }
}
