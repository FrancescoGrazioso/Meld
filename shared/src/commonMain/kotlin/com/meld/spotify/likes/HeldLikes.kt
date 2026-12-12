package com.meld.spotify.likes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.api.SongVote
import com.metrolist.shared.settings.Settings
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/**
 * The likes Meld keeps off YouTube Music: songs liked while "Send likes to YouTube Music" was off, by
 * hand or brought in from Spotify. Upstream's like state takes YouTube's list for the truth and drops
 * what it does not have; it asks here in the three places where that would lose such a like.
 *
 * Each is kept with the moment it was made, the only date it has when Spotify does not know the song.
 * A like stops being held when YouTube turns out to have it, or when the user takes it back. Turning
 * the switch on again sends nothing: what is held stays held, and only new likes go to YouTube.
 */
object HeldLikes {
    private val json = Json { ignoreUnknownKeys = true }
    private var loadedFrom: Settings? = null

    // Compose state, so the order of the liked songs follows it.
    private var held by mutableStateOf<Map<String, Long>>(emptyMap())

    /** Song id to when it was liked, epoch milliseconds. */
    val likes: Map<String, Long> get() = current()

    fun isHeld(songId: String): Boolean = songId in current()

    /**
     * The part of [votes] that goes to YouTube. A like made while the user keeps likes off YouTube is held
     * instead; taking back a held like sends nothing either, as YouTube never had it. Everything else goes:
     * un-liking a song YouTube has removes it there in either mode, or it would come back at the next read.
     */
    internal fun forYouTube(
        votes: Map<String, SongVote>,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): Map<String, SongVote> {
        val before = current()
        val after = before.toMutableMap()
        val sending = Settings.shared.meldLikesToYouTube
        val out = LinkedHashMap<String, SongVote>()
        votes.forEach { (id, vote) ->
            when {
                vote == SongVote.LIKE && !sending -> after.getOrPut(id) { now }
                vote == SongVote.LIKE -> {
                    after.remove(id)
                    out[id] = vote
                }
                id in before -> {
                    after.remove(id)
                    // A dislike is still YouTube's to know.
                    if (vote == SongVote.DISLIKE) out[id] = vote
                }
                else -> out[id] = vote
            }
        }
        store(after)
        return out
    }

    /**
     * Holds a like Meld itself put in the list, as made at [at]: the one that takes the place of a song the
     * old app left under a Spotify name. A like already held keeps its date.
     */
    internal fun hold(
        songId: String,
        at: Long,
    ) {
        val before = current()
        if (songId !in before) store(before + (songId to at))
    }

    /** YouTube lists [remoteIds] as liked: those are its own now. */
    fun confirmedByYouTube(remoteIds: Set<String>) {
        val before = current()
        if (before.keys.any { it in remoteIds }) store(before - remoteIds)
    }

    /** Forgets every held like that is not among [likedIds]: taken back some other way. */
    fun retain(likedIds: Set<String>) {
        val before = current()
        if (before.keys.any { it !in likedIds }) store(before.filterKeys { it in likedIds })
    }

    private fun current(): Map<String, Long> {
        val settings = Settings.shared
        if (loadedFrom !== settings) {
            loadedFrom = settings
            held = runCatching { json.decodeFromString<Map<String, Long>>(settings.meldHeldLikesJson) }.getOrDefault(emptyMap())
        }
        return held
    }

    private fun store(likes: Map<String, Long>) {
        if (likes == held) return
        held = likes
        Settings.shared.meldHeldLikesJson = json.encodeToString(likes)
    }
}
