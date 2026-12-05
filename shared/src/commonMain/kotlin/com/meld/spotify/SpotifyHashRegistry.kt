package com.meld.spotify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Persisted-query hashes per GraphQL operation. Candidates are tried in the order: last hash
 * Spotify accepted, remote (or cached) current and previous, bundled current and previous.
 */
internal class SpotifyHashRegistry(
    private val fetch: (suspend () -> String?)? = null,
    load: () -> String? = { null },
    private val save: (String) -> Unit = {},
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val log: (String) -> Unit = {},
) {
    private data class Entry(
        val hash: String,
        val previous: String?,
    )

    private class Registry(
        val updated: Instant,
        val operations: Map<String, Entry>,
    )

    private val mutex = Mutex()
    private val accepted = MutableStateFlow(emptyMap<String, String>())
    private var lastRefreshAt: Long? = null

    @Volatile
    private var remote: Registry? = load()?.let(::parse)?.takeUnless { it.updated < BUNDLED_UPDATED }

    fun candidates(operation: String): List<String> {
        val remoteEntry = remote?.operations?.get(operation)
        val bundled = BUNDLED[operation]
        return listOfNotNull(
            accepted.value[operation],
            remoteEntry?.hash,
            remoteEntry?.previous,
            bundled?.hash,
            bundled?.previous,
        ).distinct()
    }

    fun markAccepted(
        operation: String,
        hash: String,
    ) {
        accepted.update { it + (operation to hash) }
    }

    /** Returns true when a newer valid registry was downloaded. At most one attempt per [REFRESH_INTERVAL_MS]. */
    suspend fun refresh(): Boolean =
        mutex.withLock {
            val fetch = fetch ?: return false
            val now = clock()
            lastRefreshAt?.let { if (now - it < REFRESH_INTERVAL_MS) return false }
            lastRefreshAt = now
            val text =
                try {
                    fetch()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    log("Hash registry download failed: ${error::class.simpleName}")
                    null
                } ?: return false
            val downloaded = parse(text)
            val current = remote
            if (downloaded == null || downloaded.updated < (current?.updated ?: BUNDLED_UPDATED)) {
                log("Hash registry download rejected (invalid or older than the known one)")
                return false
            }
            if (downloaded.operations == current?.operations) return false
            remote = downloaded
            accepted.value = emptyMap()
            save(text)
            log("Hash registry updated: ${downloaded.operations.size} operations")
            true
        }

    private fun parse(text: String): Registry? =
        runCatching {
            val root = lenientJson.parseToJsonElement(text) as JsonObject
            require(root.int("schema_version") == 1)
            val operations =
                requireNotNull(root.obj("operations"))
                    .mapNotNull { (name, value) ->
                        val entry = value as? JsonObject ?: return@mapNotNull null
                        val hash = entry.str("hash")?.takeIf(HASH::matches)
                        if (hash == null || name !in BUNDLED) return@mapNotNull null
                        // The published registry could not find this operation in the web player it read, so what it
                        // holds is only the last hash it once saw: the bundled one is newer.
                        if (entry.str("status") == "not_in_bundle") return@mapNotNull null
                        name to Entry(hash, entry.str("previous_hash")?.takeIf(HASH::matches))
                    }.toMap()
            require(operations.isNotEmpty())
            Registry(Instant.parse(requireNotNull(root.str("last_updated"))), operations)
        }.getOrNull()

    companion object {
        // Its own file: the one without "-v2" is read by the Android-only Meld of before, whose requests are
        // other than these and must not be handed the hashes of these.
        const val DEFAULT_URL = "https://francescograzioso.github.io/Meld/spotify-gql-hashes-v2.json"
        private const val REFRESH_INTERVAL_MS = 10 * 60_000L
        private val HASH = Regex("[0-9a-f]{64}")
        private val lenientJson = Json { ignoreUnknownKeys = true }

        // Copied from docs/spotify-gql-hashes.json; regenerate both values together at every release.
        private val BUNDLED_UPDATED = Instant.parse("2026-12-05T13:09:56Z")
        private val BUNDLED =
            mapOf(
                "profileAttributes" to
                    Entry(
                        "08ffb4730af3746e04a8301396f20875dbbce10c75243803091a9274eacc8ac0",
                        "b197b5adb4b761690f76ad9d9fb278c14c14e7331f357c04a56e7001af7106e0",
                    ),
                "libraryV3" to
                    Entry(
                        "83c39c86ce0bd2f045ba068154ef1bf7a75483951fa1c7f1bf28a77b9540f38c",
                        "390c78e5b951029bad359785e69b07b536a509c581cbcd0aded5e5067f187455",
                    ),
                "fetchPlaylist" to
                    Entry(
                        "9d10e82a075b6d371a5a8161fc8b1b802ca55971d52bb79d127a0251a432c57e",
                        "21ea11a6ac75a5f3e01fd365d29c18e0a4a8b7dc09f89bbb5d73910190c6acaf",
                    ),
                "fetchLibraryTracks" to
                    Entry("087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240", null),
                // The first is the web player's current search; the second its older one, kept for as long as Spotify answers it.
                "searchDesktop" to
                    Entry(
                        "dd4baf2c2759133c5422531bda654eadd8363589991778e0496abb8b9d9a40bc",
                        "eef7cc54888d91bdd6802623477873caa3948ae173a0c34fd86827b267e94c03",
                    ),
                "queryArtistOverview" to
                    Entry(
                        "eafb1620d783ece118e72fbfede2b0064483e029d3c1aafafa1c2de0e25a89e7",
                        "9f8134ef565e78621f1e1793555bd6633c5ac144ae0f89604ed3ae3f80b3c8e6",
                    ),
                "getAlbum" to
                    Entry(
                        "0b6ce3511e1b02e4a40fa95440f992acbe85080eb308af9194322d708fc1914f",
                        "11c9cad9cb24c4f9e25ef9456f68621cfd6006a90f679e729c1d2f2fd70dfe16",
                    ),
                "queryWhatsNewFeed" to
                    Entry(
                        "d889c8c936ab192af8ced595427f5ba2acdf63478fdc0a181c8d477f8322630e",
                        "3b53dede3c6054e8b7c962dd280eb6761c5d1c82b06b039f4110d76a62b4966b",
                    ),
                "addToPlaylist" to
                    Entry(
                        "b907ad6b088d5bf7680fa81198996d58398c2d55dfcdf59fcc959e0be98a418a",
                        "47b2a1234b17748d332dd0431534f22450e9ecbb3d5ddcdacbd83368636a0990",
                    ),
                "removeFromPlaylist" to
                    Entry(
                        "b907ad6b088d5bf7680fa81198996d58398c2d55dfcdf59fcc959e0be98a418a",
                        "47b2a1234b17748d332dd0431534f22450e9ecbb3d5ddcdacbd83368636a0990",
                    ),
                "moveItemsInPlaylist" to
                    Entry(
                        "b907ad6b088d5bf7680fa81198996d58398c2d55dfcdf59fcc959e0be98a418a",
                        "47b2a1234b17748d332dd0431534f22450e9ecbb3d5ddcdacbd83368636a0990",
                    ),
                "editablePlaylists" to
                    Entry("d5c4b8096437dcc2ac9528c91dfcd299e35b747cda2f8f75d28f41f49c5092ba", null),
                "addToLibrary" to
                    Entry(
                        "896ebcb47815681340860d121cb5d494e157e2a78d3950385cd54e0393c67148",
                        "1ad0d40b3c09660d818b9e770eb1e84745dfbe941df159a64f8772b6fa2bfc3a",
                    ),
                "removeFromLibrary" to
                    Entry(
                        "896ebcb47815681340860d121cb5d494e157e2a78d3950385cd54e0393c67148",
                        "1ad0d40b3c09660d818b9e770eb1e84745dfbe941df159a64f8772b6fa2bfc3a",
                    ),
                // From the site's browse pages, which are loaded apart from the rest.
                "browsePage" to
                    Entry(
                        "6725ed9af4252225fb94a93debf333e019889f1e2ee732642a3285d0f342ed2d",
                        "f5c4e6d668f5716464a231c1cc8b22c1cbf6ad68b09929fd7de813a30581298b",
                    ),
                "home" to
                    Entry(
                        "e8cedfc1aa7cc8bad7a83a3f39456164fbca7eb92dd626640a5910991ec898c0",
                        "5fb7da7a03ee2776c0670856609cb85a189a3cecc36cc160b91cde79063b9cf1",
                    ),
            )
    }
}
