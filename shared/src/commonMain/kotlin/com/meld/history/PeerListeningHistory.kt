package com.meld.history

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.daos.HistoryRow
import com.metrolist.shared.db.entities.Event
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.db.refreshHistoryPlaylists
import com.metrolist.shared.db.localUtcOffsetMinutes
import com.metrolist.shared.db.toStoredHistoryRow
import com.metrolist.shared.deviceconnect.AccountIdentity
import com.metrolist.shared.deviceconnect.AccountIdentitySnapshot
import com.metrolist.shared.deviceconnect.DeviceCrypto
import com.metrolist.shared.deviceconnect.DevicePairStore
import com.metrolist.shared.deviceconnect.fromBase64
import com.metrolist.shared.deviceconnect.toBase64
import com.metrolist.shared.listentogether.network.compressListenTogetherPayload
import com.metrolist.shared.listentogether.network.decompressListenTogetherPayload
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.md5Hex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Instant

@Serializable
internal data class ListeningOccurrence(
    val timestamp: Long,
    val day: Long,
    val playTimeMs: Long? = null,
    val utcOffsetMinutes: Int? = null,
    val occurrenceId: String? = null,
    val remoteOrder: Int = 0,
    val remoteTokenDigest: String? = null,
)

@Serializable
internal data class PeerListeningTrack(
    val id: String,
    val title: String,
    val artists: List<String>,
    val album: String?,
    val albumId: String?,
    val thumbnail: String?,
    val duration: Long?,
    val localPlays: List<ListeningOccurrence>,
    val youtubePlays: List<ListeningOccurrence>,
) {
    fun song() =
        SongItem(
            id = id,
            title = title,
            thumbnail = thumbnail?.takeIf { it.startsWith("https://") },
            artists = artists.map { ArtistTiny(id = null, name = it) },
            album = album?.let { AlbumTiny(albumId, it) },
            duration = duration,
        )
}

@Serializable
internal data class PeerListeningSnapshot(
    val deviceId: String,
    val revision: Long,
    val tracks: List<PeerListeningTrack>,
    val deletions: List<PeerListeningDeletion> = emptyList(),
    val estimatedDeletions: List<EstimatedHistoryDeletion> = emptyList(),
)

@Serializable
private data class CachedPeerListeningSnapshot(
    val account: String,
    val deviceId: String,
    val revision: Long,
    val packet: String,
)

data class RankedPlaylistSong(
    val song: SongItem,
    val playCount: Int,
    val lastPlayedAt: Long,
)

private const val MAX_HISTORY_BYTES = 64 * 1024 * 1024

/**
 * Device Connect sends complete snapshots of each paired device's own listening history.
 * Keeping them separate from the music database makes retries and deletions idempotent.
 */
internal object PeerListeningHistory {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _changes = MutableStateFlow(0L)
    val changes = _changes.asStateFlow()
    private val _materializedChanges = MutableStateFlow(0L)
    val materializedChanges = _materializedChanges.asStateFlow()

    fun enabled(settings: Settings): Boolean =
        settings.deviceConnectEnabled && settings.deviceConnectHistorySyncEnabled && !settings.pauseListenHistory

    suspend fun outgoing(
        database: MusicDatabase,
        settings: Settings,
        deviceId: String,
    ): Pair<Long, ByteArray> =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                val snapshotContents =
                    database.withDatabaseTransaction {
                        val rows = database.dao().historyRows().filterNot { it.event.isPeerHistory() }
                        val origins = database.registerListeningOrigins(rows.map { it.event }, deviceId)
                        PeerListeningSnapshot(
                            deviceId, 0,
                            nativeListeningTracks(rows, origins),
                            database.peerListeningDeletions(),
                            database.estimatedHistoryDeletions(),
                        )
                    }
                val hash = DeviceCrypto.sha256(json.encodeToString(snapshotContents).encodeToByteArray()).toBase64()
                if (hash != settings.deviceConnectHistoryHash) {
                    settings.deviceConnectHistoryRevision =
                        maxOf(settings.deviceConnectHistoryRevision + 1L, Clock.System.now().toEpochMilliseconds())
                    settings.deviceConnectHistoryHash = hash
                    settings.flush()
                }
                val revision = settings.deviceConnectHistoryRevision
                val snapshot = snapshotContents.copy(revision = revision)
                val encoded = json.encodeToString(snapshot).encodeToByteArray()
                require(encoded.size <= MAX_HISTORY_BYTES) { "Listening history exceeds the sync size limit" }
                revision to compressListenTogetherPayload(encoded)
            }
        }

    suspend fun accept(
        settings: Settings,
        peerId: String,
        identity: AccountIdentitySnapshot,
        bytes: ByteArray,
    ) = withContext(Dispatchers.Default) {
        val snapshot = decode(bytes)
        require(snapshot.deviceId == peerId && snapshot.revision > 0) { "Invalid listening history identity" }
        require(snapshot.tracks.distinctBy { it.id }.size == snapshot.tracks.size) { "Duplicate listening tracks" }
        require(snapshot.tracks.all { track ->
            track.id.isNotBlank() && track.id.length <= 512 && !track.id.startsWith("local_") &&
                track.title.length <= 4096 &&
                (track.localPlays + track.youtubePlays).all {
                    it.timestamp >= 0L && it.day in 0L..100_000L && (it.playTimeMs == null || it.playTimeMs >= 0L) &&
                        (it.utcOffsetMinutes == null || it.utcOffsetMinutes in -1440..1440) &&
                        (it.occurrenceId == null || isListeningOccurrenceId(it.occurrenceId)) &&
                        (it.remoteTokenDigest == null || it.remoteTokenDigest.length == 32 && it.remoteTokenDigest.all { char -> char in '0'..'9' || char in 'a'..'f' })
                }
        }) { "Invalid listening history track" }
        val origins = snapshot.tracks.flatMap { it.localPlays }.mapNotNull { it.occurrenceId }
        require(origins.distinct().size == origins.size) { "Duplicate listening occurrence IDs" }
        require(snapshot.deletions.all {
            isListeningOccurrenceId(it.occurrenceId) && it.songId.isNotBlank() && it.songId.length <= 512 && it.timestamp >= 0L
        }) { "Invalid listening history deletion" }
        require(snapshot.estimatedDeletions.all { it.isValid() }) { "Invalid estimated listening history deletion" }
        mutex.withLock {
            if (!enabled(settings) || AccountIdentity.snapshot().cacheKey() != identity.cacheKey()) return@withLock
            val account = identity.cacheKey()
            val pairedIds = DevicePairStore(settings).pairsFor(identity).mapTo(hashSetOf()) { it.peerDeviceId }
            if (peerId !in pairedIds) return@withLock
            val stored = cached(settings).filter { it.account == account && it.deviceId in pairedIds }
            if (stored.any { it.deviceId == peerId && it.revision >= snapshot.revision }) return@withLock
            val updated = stored.filterNot { it.deviceId == peerId } +
                CachedPeerListeningSnapshot(account, peerId, snapshot.revision, bytes.toBase64())
            settings.deviceConnectHistorySnapshots = json.encodeToString(updated)
            settings.flush()
            _changes.value++
        }
    }

    suspend fun forget(
        settings: Settings,
        peerId: String,
        identity: AccountIdentitySnapshot,
    ) = withContext(Dispatchers.Default) {
        mutex.withLock {
            val current = cached(settings)
            val remaining = current.filterNot { it.deviceId == peerId && it.account == identity.cacheKey() }
            if (remaining.size != current.size) {
                settings.deviceConnectHistorySnapshots = json.encodeToString(remaining)
                settings.flush()
                _changes.value++
            }
        }
    }

    suspend fun reconcile(
        database: MusicDatabase,
        settings: Settings,
        identity: AccountIdentitySnapshot,
    ) = withContext(Dispatchers.Default) {
        val active = settings.deviceConnectEnabled && settings.deviceConnectHistorySyncEnabled
        val pairedIds = if (active) DevicePairStore(settings).pairsFor(identity).mapTo(hashSetOf()) { it.peerDeviceId } else emptySet()
        val peers = mutex.withLock {
            cached(settings)
                .filter { it.account == identity.cacheKey() && it.deviceId in pairedIds }
                .mapNotNull { peer ->
                    runCatching { decode(peer.packet.fromBase64()) }.getOrElse { error ->
                        Logger.w("DeviceHistorySync", "Could not read paired listening history", error)
                        null
                    }
                }
        }
        val changed = database.materializePeerHistory(peers, active, settings.deviceConnectDeviceId)
        if (changed) _materializedChanges.value++
        if (active || changed) database.refreshHistoryPlaylists(forceRefresh = true)
    }

    private fun AccountIdentitySnapshot.cacheKey(): String = if (anonymous) "anonymous" else fingerprint

    private fun cached(settings: Settings): List<CachedPeerListeningSnapshot> =
        runCatching {
            settings.deviceConnectHistorySnapshots
                .takeIf { it.isNotBlank() }
                ?.let { json.decodeFromString<List<CachedPeerListeningSnapshot>>(it) }
                .orEmpty()
        }.getOrElse { error ->
            Logger.w("DeviceHistorySync", "Could not load paired listening histories", error)
            emptyList()
        }

    private fun decode(bytes: ByteArray): PeerListeningSnapshot =
        json.decodeFromString(decompressListenTogetherPayload(bytes, MAX_HISTORY_BYTES).decodeToString())

}

val pairedHistoryUpdates = PeerListeningHistory.materializedChanges

internal fun nativeListeningTracks(
    rows: List<HistoryRow>,
    origins: Map<Long, String>,
): List<PeerListeningTrack> =
        rows
            .filter { !it.event.isPeerHistory() && it.event.songId.isNotBlank() && !it.event.songId.startsWith("local_") }
            .groupBy { it.event.songId }
            .entries.sortedBy { it.key }.map { (id, rows) ->
                val latest = rows.first().toStoredHistoryRow()
                val local = mutableListOf<ListeningOccurrence>()
                val youtube = mutableListOf<ListeningOccurrence>()
                for (row in rows) {
                    val event = row.event
                    val playedAt = event.timestamp.toInstant(TimeZone.UTC).toEpochMilliseconds()
                    val day = listeningDay(event, playedAt)
                    val offset = event.utcOffsetMinutes ?: localUtcOffsetMinutes(playedAt)
                    val occurrence = ListeningOccurrence(
                        playedAt, day, event.playTime.takeIf { event.playTimeKnown }, offset,
                        origins[event.id], event.remoteOrder,
                        (row.snapshotToken ?: event.remoteFeedbackToken)?.takeIf { event.source == "YOUTUBE" }?.let(::md5Hex),
                    )
                    (if (event.source == "YOUTUBE") youtube else local).add(occurrence)
                }
                PeerListeningTrack(
                    id, latest.title,
                    latest.artistNames ?: latest.artists.split(", ").filter(String::isNotBlank),
                    latest.album, latest.albumId,
                    latest.thumbnailUrl?.takeIf { it.startsWith("https://") },
                    latest.duration,
                    local.sortedWith(compareBy<ListeningOccurrence> { it.timestamp }.thenBy { it.day }),
                    youtube.sortedWith(compareBy<ListeningOccurrence> { it.timestamp }.thenBy { it.day }.thenBy { it.remoteOrder }),
                )
            }

internal fun listeningDay(event: Event, playedAt: Long): Long =
    event.utcOffsetMinutes?.let { (playedAt + it * 60_000L) / 86_400_000L }
        ?: Instant.fromEpochMilliseconds(playedAt)
            .toLocalDateTime(TimeZone.currentSystemDefault()).date.toEpochDays()
