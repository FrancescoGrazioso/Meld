package com.meld.history

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.daos.HistoryRow
import com.metrolist.shared.db.entities.Event
import com.metrolist.shared.db.entities.HistoryProvenance
import com.metrolist.shared.db.entities.HistorySnapshot
import com.metrolist.shared.db.toStoredHistoryRow
import com.metrolist.shared.db.upsertHistorySongs
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.deviceconnect.DeviceCrypto
import com.metrolist.shared.deviceconnect.toBase64
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.utils.md5Hex
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

internal const val PEER_LOCAL_SOURCE = "DEVICE_CONNECT"
internal const val PEER_YOUTUBE_SOURCE = "DEVICE_CONNECT_YOUTUBE"
private const val ORIGIN_PREFIX = "meld-peer-origin:"
private const val COPY_PREFIX = "meld-peer-copy:"
private const val LOCAL_COPY_PREFIX = "${COPY_PREFIX}local:"
private const val DELETION_PREFIX = "meld-peer-delete:"

internal fun Event.isPeerHistory(): Boolean = source == PEER_LOCAL_SOURCE || source == PEER_YOUTUBE_SOURCE

internal fun isListeningOccurrenceId(id: String): Boolean {
    val device = id.substringBefore(':')
    val event = id.substringAfter(':', "")
    return device.length in 1..128 && event.length in 1..64 &&
        (device + event).all { it.code < 128 && (it.isLetterOrDigit() || it == '-' || it == '_') }
}

@Serializable
internal data class PeerListeningDeletion(
    val occurrenceId: String,
    val songId: String,
    val timestamp: Long,
)

private data class PeerHistoryCopy(
    val key: String,
    val song: SongItem,
    val play: ListeningOccurrence,
    val source: String,
)

private fun historyKey(vararg parts: String): String = md5Hex(Json.encodeToString(parts.toList()))

private fun Event.canHaveOrigin(): Boolean =
    source != "YOUTUBE" && !isPeerHistory() && songId.isNotBlank() && !songId.startsWith("local_")

internal suspend fun MusicDatabase.registerListeningOrigins(
    events: List<Event>,
    deviceId: String,
): Map<Long, String> {
    val origins = dao().peerHistoryProvenance(ORIGIN_PREFIX)
        .mapNotNull { row -> row.eventId?.let { it to row.source.removePrefix(ORIGIN_PREFIX) } }
        .toMap().toMutableMap()
    for (event in events) {
        if (!event.canHaveOrigin() || event.id in origins) continue
        if (deviceId.isBlank()) continue
        // Persist a random occurrence identifier so restoring an old database cannot reuse a row ID.
        val nonce = DeviceCrypto.secureRandomBytes(16).toBase64().trimEnd('=').replace('+', '-').replace('/', '_')
        val origin = "$deviceId:$nonce"
        if (!isListeningOccurrenceId(origin)) continue
        dao().insert(
            HistoryProvenance(
                ORIGIN_PREFIX + origin, 0, event.songId,
                event.timestamp.toInstant(TimeZone.UTC).toEpochMilliseconds(), null, event.id,
            ),
        )
        origins[event.id] = origin
    }
    return origins
}

internal suspend fun MusicDatabase.peerListeningDeletions(): List<PeerListeningDeletion> =
    dao().peerHistoryProvenance(DELETION_PREFIX)
        .map { PeerListeningDeletion(it.source.removePrefix(DELETION_PREFIX), it.songId, it.playedAt) }
        .distinct().sortedBy { it.occurrenceId }

private suspend fun MusicDatabase.savePeerDeletions(deletions: Collection<PeerListeningDeletion>) {
    val existing = peerListeningDeletions().mapTo(hashSetOf()) { it.occurrenceId }
    deletions.distinctBy { it.occurrenceId }.filterNot { it.occurrenceId in existing }.forEach { deletion ->
        dao().insert(HistoryProvenance(DELETION_PREFIX + deletion.occurrenceId, 0, deletion.songId, deletion.timestamp, null, null))
    }
}

/** Called inside the same transaction that removes a user's explicitly selected history entries. */
internal suspend fun MusicDatabase.recordPeerHistoryDeletions(ids: Set<Long>, deviceId: String) {
    val events = ids.toList().chunked(500).flatMap { batch -> dao().historyEventsById(batch).map { it.event } }
    val origins = registerListeningOrigins(events, deviceId)
    val copies = dao().peerHistoryProvenance(LOCAL_COPY_PREFIX)
        .mapNotNull { row -> row.eventId?.let { it to row.source.removePrefix(LOCAL_COPY_PREFIX) } }.toMap()
    val deletions = events.mapNotNull { event ->
        val origin = origins[event.id] ?: copies[event.id]
        origin?.takeIf { !it.startsWith("legacy:") && isListeningOccurrenceId(it) }?.let {
            PeerListeningDeletion(it, event.songId, event.timestamp.toInstant(TimeZone.UTC).toEpochMilliseconds())
        }
    }
    savePeerDeletions(deletions)
    recordEstimatedHistoryDeletions(ids, deviceId)
}

/** Materialized rows are a local view of the paired snapshots, never a new source of plays. */
internal suspend fun MusicDatabase.materializePeerHistory(
    peers: List<PeerListeningSnapshot>,
    enabled: Boolean,
    deviceId: String,
): Boolean =
    withDatabaseTransaction {
        val dao = dao()
        var changed = false
        val links = dao.peerHistoryProvenance(COPY_PREFIX).associateBy { it.source }
        if ((!enabled || peers.isEmpty()) && links.isEmpty() && dao.peerHistoryEventIds().isEmpty()) return@withDatabaseTransaction false

        val rows = dao.historyRows()
        val nativeRows = rows.filterNot { it.event.isPeerHistory() }
        val origins = if (enabled) registerListeningOrigins(nativeRows.map { it.event }, deviceId) else emptyMap()
        if (enabled) savePeerDeletions(peers.flatMap { it.deletions })
        val deletions = if (enabled) peerListeningDeletions().associateBy { it.occurrenceId } else emptyMap()
        val preciseNativeIds = nativeRows.filter { row ->
            val event = row.event
            val deleted = origins[event.id]?.let(deletions::get)
            deleted != null && deleted.songId == event.songId &&
                deleted.timestamp == event.timestamp.toInstant(TimeZone.UTC).toEpochMilliseconds()
        }.map { it.event.id }.toSet()
        val estimatedNativeIds =
            if (enabled) estimatedPeerDeletionIds(peers.flatMap { it.estimatedDeletions }, nativeRows) else emptySet()
        val removedNativeIds = preciseNativeIds + estimatedNativeIds
        if (removedNativeIds.isNotEmpty()) {
            removedNativeIds.toList().chunked(500).forEach { dao.deleteHistoryIds(it) }
            changed = true
        }

        val local = if (enabled) nativeListeningTracks(nativeRows.filterNot { it.event.id in removedNativeIds }, origins) else emptyList()
        val estimatedDeletions = if (enabled) estimatedHistoryDeletions() else emptyList()
        val filteredPeers = peers.map { withoutEstimatedDeletions(it, estimatedDeletions) }
        val desired = if (enabled) missingPeerCopies(local, filteredPeers, deletions).associateBy { it.key } else emptyMap()
        val current = rows.filter { it.event.isPeerHistory() }.associateBy { it.event.id }
        val linkedIds = links.values.mapNotNull { it.eventId }.toSet()
        val obsolete = mutableListOf<HistoryProvenance>()
        val additions = mutableListOf<PeerHistoryCopy>()

        for ((key, link) in links) {
            val candidate = desired[key]
            if (link.eventId == null) {
                // A date-only imported copy deleted here should stay hidden while the source still has it.
                if (enabled && candidate == null) obsolete += link
            } else if (candidate == null || current[link.eventId]?.matches(candidate) != true) {
                obsolete += link
                if (candidate != null) additions += candidate
            }
        }
        desired.values.filterTo(additions) { it.key !in links }

        if (obsolete.isNotEmpty()) {
            obsolete.map { it.source }.chunked(500).forEach { dao.deletePeerHistoryProvenance(it) }
            obsolete.mapNotNull { it.eventId }.chunked(500).forEach { dao.deleteHistoryIds(it) }
            changed = true
        }
        val orphanIds = current.keys - linkedIds
        if (orphanIds.isNotEmpty()) {
            orphanIds.toList().chunked(500).forEach { dao.deleteHistoryIds(it) }
            changed = true
        }
        if (additions.isNotEmpty()) {
            val songs = additions.map { it.song }.distinctBy { it.id }
            val stored = songs.map { it.id }.chunked(500).flatMap { dao.getSongsByIds(it) }.mapTo(hashSetOf()) { it.id }
            songs.filterNot { it.id in stored }.chunked(200).forEach { dao.upsertHistorySongs(it) }
            for (copy in additions) {
                val play = copy.play
                val id =
                    dao.insert(
                        Event(
                            songId = copy.song.id,
                            timestamp = Instant.fromEpochMilliseconds(play.timestamp).toLocalDateTime(TimeZone.UTC),
                            playTime = play.playTimeMs ?: 0L,
                            playTimeKnown = play.playTimeMs != null,
                            source = copy.source,
                            utcOffsetMinutes = play.utcOffsetMinutes,
                            remoteOrder = play.remoteOrder,
                            remoteDateLabel = if (copy.source == PEER_YOUTUBE_SOURCE) dateLabel(play.day) else null,
                        ),
                    )
                check(id > 0) { "Could not store paired listening history" }
                dao.insert(
                    HistorySnapshot(
                        eventId = id,
                        title = copy.song.title,
                        artists = copy.song.artists.joinToString(", ") { it.name },
                        album = copy.song.album?.name,
                        duration = copy.song.duration,
                        thumbnailUrl = copy.song.thumbnail,
                        artistNamesJson = Json.encodeToString(copy.song.artists.map { it.name }),
                        albumId = copy.song.album?.id,
                    ),
                )
                dao.insert(HistoryProvenance(copy.key, 0, copy.song.id, play.timestamp, null, id))
            }
            changed = true
        }
        changed
    }

private fun dateLabel(day: Long): String =
    Instant.fromEpochMilliseconds(day * 86_400_000L).toLocalDateTime(TimeZone.UTC).date.toString()

private fun HistoryRow.matches(copy: PeerHistoryCopy): Boolean {
    val stored = toStoredHistoryRow()
    return event.source == copy.source && stored.playedAt == copy.play.timestamp &&
        stored.playTimeMs == copy.play.playTimeMs && event.utcOffsetMinutes == copy.play.utcOffsetMinutes &&
        event.remoteOrder == copy.play.remoteOrder &&
        (copy.source != PEER_YOUTUBE_SOURCE || event.remoteDateLabel == dateLabel(copy.play.day)) &&
        stored.title == copy.song.title && stored.artistNames.orEmpty() == copy.song.artists.map { it.name } &&
        stored.album == copy.song.album?.name && stored.albumId == copy.song.album?.id &&
        stored.duration == copy.song.duration && stored.thumbnailUrl == copy.song.thumbnail
}

private fun missingPeerCopies(
    local: List<PeerListeningTrack>,
    peers: List<PeerListeningSnapshot>,
    deletions: Map<String, PeerListeningDeletion>,
): List<PeerHistoryCopy> =
    buildList {
        val localBySong = local.associateBy { it.id }
        val copiesBySong = peers.sortedBy { it.deviceId }.flatMap { it.tracks }.groupBy { it.id }
        for ((songId, copies) in copiesBySong) {
            val native = localBySong[songId]
            val localIds = native?.localPlays.orEmpty().mapNotNull { it.occurrenceId }.toSet()
            val localTimestamps = native?.localPlays.orEmpty().mapTo(hashSetOf()) { it.timestamp }
            val candidates = copies.flatMap { track -> track.localPlays.map { play -> track to play } }
            val identifiedTimes = candidates.filter { it.second.occurrenceId != null }.mapTo(hashSetOf()) { it.second.timestamp }
            val identified = candidates.filter { it.second.occurrenceId != null }.groupBy { it.second.occurrenceId }
            for ((id, group) in identified) {
                if (id == null || id in localIds) continue
                val (track, play) = group.maxByOrNull { it.second.playTimeMs ?: -1 } ?: continue
                val deleted = deletions[id]
                if (deleted != null && deleted.songId == songId && deleted.timestamp == play.timestamp) continue
                add(PeerHistoryCopy(LOCAL_COPY_PREFIX + id, track.song(), play, PEER_LOCAL_SOURCE))
            }
            val legacy = candidates.filter { it.second.occurrenceId == null && it.second.timestamp !in localTimestamps && it.second.timestamp !in identifiedTimes }
                .distinctBy { it.second.timestamp }
            for ((track, play) in legacy) {
                val id = "legacy:" + historyKey(songId, play.timestamp.toString())
                add(PeerHistoryCopy(LOCAL_COPY_PREFIX + id, track.song(), play, PEER_LOCAL_SOURCE))
            }

            val nativeYoutubeCounts = native?.youtubePlays.orEmpty().groupingBy { it.day }.eachCount()
            val youtubeCandidates =
                copies.flatMap { track ->
                    track.youtubePlays.groupBy { it.day }.map { (day, plays) -> day to (track to plays) }
                }.groupBy({ it.first }, { it.second })
            for ((day, groups) in youtubeCandidates) {
                val (track, plays) = groups.maxByOrNull { it.second.size } ?: continue
                val nativeCount = nativeYoutubeCounts[day] ?: 0
                plays.drop(nativeCount).forEachIndexed { index, play ->
                    add(PeerHistoryCopy(COPY_PREFIX + historyKey("youtube", songId, day.toString(), (nativeCount + index).toString()), track.song(), play, PEER_YOUTUBE_SOURCE))
                }
            }
        }
    }
