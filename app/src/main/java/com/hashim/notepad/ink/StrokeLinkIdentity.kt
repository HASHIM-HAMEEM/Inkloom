package com.hashim.notepad.ink

import androidx.ink.strokes.Stroke
import java.security.MessageDigest

/**
 * Stable identity for a persisted stroke link. AndroidX Ink strokes do not expose a durable id, so
 * the identity is derived from the exact stored stroke payload and an occurrence ordinal. The
 * ordinal only distinguishes identical strokes; a removed occurrence is therefore absent rather
 * than silently retargeting a link to a different list index.
 */
object StrokeLinkIdentity {
    fun key(stroke: Stroke, occurrence: Int = 0): String =
        "stroke:${sha256(StrokeStore.encode(listOf(stroke)))}:$occurrence"

    fun keys(strokes: List<Stroke>): List<String> {
        val occurrences = HashMap<String, Int>()
        return strokes.map { stroke ->
            val digest = sha256(StrokeStore.encode(listOf(stroke)))
            val occurrence = occurrences.getOrDefault(digest, 0)
            occurrences[digest] = occurrence + 1
            "stroke:$digest:$occurrence"
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
