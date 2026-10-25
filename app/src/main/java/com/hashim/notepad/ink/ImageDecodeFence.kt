package com.hashim.notepad.ink

/** Background decode results may publish only to the same page, source revision, and generation. */
internal object ImageDecodeFence {
    fun accepts(
        requestedPageId: String,
        currentPageId: String?,
        requestedRevision: String,
        currentRevision: String?,
        requestedGeneration: Long,
        currentGeneration: Long,
    ): Boolean = requestedPageId == currentPageId &&
        requestedRevision == currentRevision &&
        requestedGeneration == currentGeneration
}
