package com.meld.spotify.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * When each Spotify list was last played in Meld, by the name the queue has for it ([queueSourceOf]). Spotify
 * dates what it played itself and knows nothing of what Meld plays, so "recently played" needs both.
 * Kept as one text, a list and its time on each line, the latest [KEPT] of them.
 */
class SpotifyLastPlays(
    read: () -> String,
    private val write: (String) -> Unit,
    private val now: () -> Long,
) {
    private val mutablePlays =
        MutableStateFlow(
            read()
                .lineSequence()
                .mapNotNull { line ->
                    val time = line.substringAfterLast(SEPARATOR, "").toLongOrNull() ?: return@mapNotNull null
                    line.substringBeforeLast(SEPARATOR) to time
                }.toMap(),
        )

    val plays: StateFlow<Map<String, Long>> = mutablePlays.asStateFlow()

    fun played(source: String) {
        if (source.isBlank() || SEPARATOR in source || '\n' in source) return
        val plays =
            (mutablePlays.value + (source to now()))
                .entries
                .sortedByDescending { it.value }
                .take(KEPT)
                .associate { it.key to it.value }
        mutablePlays.value = plays
        write(plays.entries.joinToString("\n") { "${it.key}$SEPARATOR${it.value}" })
    }

    private companion object {
        const val SEPARATOR = '\t'
        const val KEPT = 300
    }
}
