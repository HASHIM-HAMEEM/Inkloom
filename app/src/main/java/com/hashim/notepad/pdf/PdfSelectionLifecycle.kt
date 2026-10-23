package com.hashim.notepad.pdf

/**
 * Monotonic lifecycle token for selection work that can outlive a gesture or page session.
 * The token is deliberately not saveable state: it only authorizes in-flight work in memory.
 */
internal class PdfSelectionLoadToken {
    private var generation = 0L

    fun begin(): Long = ++generation

    fun invalidate(): Long = ++generation

    fun isCurrent(token: Long): Boolean = token == generation
}
