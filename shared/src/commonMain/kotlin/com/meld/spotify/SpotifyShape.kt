package com.meld.spotify

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What an answer of Spotify's is made of, without what it says: the names of the fields, how many entries a
 * list has and what its first one is made of. Only the fields that name a kind (`__typename`, `type`) keep
 * their value. It is what a parser has to agree with, so it is what gets logged when one has to be written or
 * mended: `adb logcat -s MeldSpotifyShape`.
 */
internal fun JsonElement.shape(depth: Int = SHAPE_DEPTH): String =
    when (this) {
        is JsonNull -> "null"
        is JsonPrimitive -> if (isString) "s" else "n"
        is JsonArray -> if (isEmpty()) "[]" else if (depth <= 0) "[$size]" else "[$size×${first().shape(depth - 1)}]"
        is JsonObject ->
            if (depth <= 0) {
                "{…}"
            } else {
                entries.joinToString(",", "{", "}") { (key, value) ->
                    val kind = (value as? JsonPrimitive)?.takeIf { key in KIND_FIELDS && it.isString }?.content
                    if (kind != null) "$key=$kind" else "$key:${value.shape(depth - 1)}"
                }
            }
    }

/** [text] in pieces a log line holds, each led by [label] and its number. */
internal fun logInPieces(
    label: String,
    text: String,
    log: (String) -> Unit,
) {
    val pieces = text.chunked(SHAPE_LINE)
    pieces.forEachIndexed { index, piece -> log("$label ${index + 1}/${pieces.size}: $piece") }
}

private val KIND_FIELDS = setOf("__typename", "type")
private const val SHAPE_DEPTH = 9
private const val SHAPE_LINE = 3000
