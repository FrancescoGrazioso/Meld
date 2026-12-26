package com.meld.history

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.daos.HistoryRow
import com.metrolist.shared.db.entities.HistoryProvenance
import com.metrolist.shared.db.toStoredHistoryRow
import com.metrolist.shared.utils.md5Hex
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val ESTIMATED_DELETE_PREFIX = "meld-peer-estimated-delete:"
private const val ESTIMATED_APPLIED_PREFIX = "meld-peer-estimated-applied:"
private const val ESTIMATED_TOKEN_PREFIX = "meld-peer-estimated-token:"

@Serializable
internal data class EstimatedHistoryDeletion(
    val id: String,
    val songId: String,
    val day: Long,
    val beforeSongId: String?,
    val afterSongId: String?,
    val tokenDigest: String? = null,
) {
    fun isValid(): Boolean =
        id.length == 32 && id.all { it in '0'..'9' || it in 'a'..'f' } &&
            songId.isNotBlank() && songId.length <= 512 && day in 0L..100_000L &&
            listOfNotNull(beforeSongId, afterSongId).all { it.isNotBlank() && it.length <= 512 } &&
            (tokenDigest == null || tokenDigest.length == 32 && tokenDigest.all { it in '0'..'9' || it in 'a'..'f' }) &&
            (tokenDigest != null || (beforeSongId != null && afterSongId != null))
}

internal data class EstimatedHistoryCandidate(
    val eventId: Long,
    val songId: String,
    val day: Long,
    val order: Int,
    val tokenDigest: String?,
)

/** Prefer a shared opaque occurrence token. Otherwise require exactly one same-day A, B, C sequence. */
internal fun uniqueEstimatedHistoryMatch(
    deletion: EstimatedHistoryDeletion,
    candidates: List<EstimatedHistoryCandidate>,
): EstimatedHistoryCandidate? {
    val day = candidates.filter { it.day == deletion.day }.sortedWith(compareBy<EstimatedHistoryCandidate> { it.order }.thenBy { it.eventId })
    if (deletion.tokenDigest != null) {
        val tokenMatches = candidates.filter { it.songId == deletion.songId && it.tokenDigest == deletion.tokenDigest }
        if (tokenMatches.isNotEmpty()) return tokenMatches.singleOrNull()
    }
    val before = deletion.beforeSongId ?: return null
    val after = deletion.afterSongId ?: return null
    return day.windowed(3)
        .filter { (a, b, c) ->
            a.songId == before && b.songId == deletion.songId && c.songId == after &&
                a.order < b.order && b.order < c.order
        }
        .map { it[1] }
        .singleOrNull()
}

internal suspend fun MusicDatabase.estimatedHistoryDeletions(): List<EstimatedHistoryDeletion> =
    dao().peerHistoryProvenance(ESTIMATED_DELETE_PREFIX)
        .mapNotNull { row -> runCatching { Json.decodeFromString<EstimatedHistoryDeletion>(row.source.removePrefix(ESTIMATED_DELETE_PREFIX)) }.getOrNull() }
        .distinctBy { it.id }.sortedBy { it.id }

private suspend fun MusicDatabase.storeEstimatedDeletions(deletions: List<EstimatedHistoryDeletion>) {
    val existing = estimatedHistoryDeletions().mapTo(hashSetOf()) { it.id }
    for (deletion in deletions.distinctBy { it.id }.filter { it.isValid() && it.id !in existing }) {
        dao().insert(HistoryProvenance(
            ESTIMATED_DELETE_PREFIX + Json.encodeToString(deletion), 0, deletion.songId,
            deletion.day * 86_400_000L, null, null,
        ))
    }
}

private fun HistoryRow.estimatedCandidate(): EstimatedHistoryCandidate {
    val play = toStoredHistoryRow()
    return EstimatedHistoryCandidate(event.id, event.songId, listeningDay(event, play.playedAt), event.remoteOrder,
        play.remoteFeedbackToken?.let(::md5Hex))
}

private fun HistoryRow.isEstimatedPlay(): Boolean =
    (event.source == "YOUTUBE" || event.source == PEER_YOUTUBE_SOURCE) && !event.playTimeKnown

private suspend fun MusicDatabase.rememberEstimatedDeletion(deletion: EstimatedHistoryDeletion, row: HistoryRow) {
    val candidate = row.estimatedCandidate()
    val key = ESTIMATED_APPLIED_PREFIX + deletion.id
    if (dao().historyProvenance(key, 0) == null) {
        dao().insert(HistoryProvenance(key, 0, row.event.songId, toStoredHistoryRowTime(row), null, null))
    }
    candidate.tokenDigest?.let { digest ->
        val tokenKey = ESTIMATED_TOKEN_PREFIX + digest
        if (dao().historyProvenance(tokenKey, 0) == null) {
            dao().insert(HistoryProvenance(tokenKey, 0, row.event.songId, toStoredHistoryRowTime(row), null, null))
        }
    }
}

private fun toStoredHistoryRowTime(row: HistoryRow): Long = row.toStoredHistoryRow().playedAt

/** Pending deletion records also filter incoming snapshots, before their source has refreshed. */
internal fun withoutEstimatedDeletions(
    snapshot: PeerListeningSnapshot,
    deletions: List<EstimatedHistoryDeletion>,
): PeerListeningSnapshot {
    if (deletions.isEmpty()) return snapshot
    data class Located(val trackIndex: Int, val playIndex: Int, val candidate: EstimatedHistoryCandidate)
    val located = mutableListOf<Located>()
    snapshot.tracks.forEachIndexed { trackIndex, track ->
        track.youtubePlays.forEachIndexed { playIndex, play ->
            located += Located(trackIndex, playIndex, EstimatedHistoryCandidate(
                located.size.toLong(), track.id, play.day, play.remoteOrder, play.remoteTokenDigest,
            ))
        }
    }
    val candidates = located.map { it.candidate }
    val removedIds = deletions.mapNotNull { uniqueEstimatedHistoryMatch(it, candidates)?.eventId }.toSet()
    if (removedIds.isEmpty()) return snapshot
    val removed = located.filter { it.candidate.eventId in removedIds }.groupBy({ it.trackIndex }, { it.playIndex }).mapValues { it.value.toSet() }
    return snapshot.copy(tracks = snapshot.tracks.mapIndexed { index, track ->
        val deleted = removed[index].orEmpty()
        track.copy(youtubePlays = track.youtubePlays.filterIndexed { playIndex, _ -> playIndex !in deleted })
    })
}

internal suspend fun MusicDatabase.isDeletedEstimatedHistoryToken(songId: String, token: String): Boolean =
    dao().historyProvenance(ESTIMATED_TOKEN_PREFIX + md5Hex(token), 0)?.songId == songId

internal suspend fun MusicDatabase.recordEstimatedHistoryDeletions(ids: Set<Long>, deviceId: String) {
    if (deviceId.isBlank()) return
    val rows = dao().historyRows().filter { it.isEstimatedPlay() }
    val selected = rows.filter { it.event.id in ids }
    if (selected.isEmpty()) return
    val deletions = mutableListOf<EstimatedHistoryDeletion>()
    for (row in selected) {
        val candidate = row.estimatedCandidate()
        val day = rows.filter { it.event.source == row.event.source }.map { it.estimatedCandidate() }
            .filter { it.day == candidate.day }.sortedWith(compareBy<EstimatedHistoryCandidate> { it.order }.thenBy { it.eventId })
        val index = day.indexOfFirst { it.eventId == candidate.eventId }
        val before = day.getOrNull(index - 1)?.songId
        val after = day.getOrNull(index + 1)?.songId
        val deletion =
            EstimatedHistoryDeletion(
                id = md5Hex(Json.encodeToString(listOf(deviceId, row.event.id.toString(), candidate.songId, candidate.day.toString()))),
                songId = candidate.songId,
                day = candidate.day,
                beforeSongId = before,
                afterSongId = after,
                tokenDigest = candidate.tokenDigest,
            )
        if (deletion.isValid()) {
            deletions += deletion
            rememberEstimatedDeletion(deletion, row)
        }
    }
    storeEstimatedDeletions(deletions)
}

/** A date-only deletion is applied once on each peer, and only to a unique native match. */
internal suspend fun MusicDatabase.estimatedPeerDeletionIds(
    incoming: List<EstimatedHistoryDeletion>,
    nativeRows: List<HistoryRow>,
): Set<Long> {
    storeEstimatedDeletions(incoming)
    val existing = dao().peerHistoryProvenance(ESTIMATED_APPLIED_PREFIX).mapTo(hashSetOf()) { it.source.removePrefix(ESTIMATED_APPLIED_PREFIX) }
    val rows = nativeRows.filter { it.event.source == "YOUTUBE" && it.isEstimatedPlay() }.associateBy { it.event.id }
    val candidates = rows.values.map { it.estimatedCandidate() }
    val result = mutableSetOf<Long>()
    for (deletion in estimatedHistoryDeletions()) {
        if (deletion.id in existing) continue
        val match = uniqueEstimatedHistoryMatch(deletion, candidates) ?: continue
        val row = rows[match.eventId] ?: continue
        rememberEstimatedDeletion(deletion, row)
        result += match.eventId
    }
    return result
}
