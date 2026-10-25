package com.hashim.notepad.ui

/**
 * Coordinates reader scroll intents independently from mutable page metadata.
 *
 * The reader receives a new Page object list when a bookmark, rotation, or other metadata changes.
 * Those updates must not be treated as a new navigation request. Stable page IDs are the durable
 * anchor; the index is only a transient lookup used by LazyListState.
 */
internal data class PdfReadAnchorScroll(
    val index: Int,
    val offset: Int,
)

internal class PdfReadAnchorCoordinator {
    private var documentKey: String? = null
    private var requestedPageId: String? = null
    private var navigationConsumed = false
    private var knownPageIds: List<String> = emptyList()
    private var anchor: Anchor? = null

    private data class Anchor(
        val pageId: String,
        val index: Int,
        val offset: Int,
    )

    /**
     * Starts (or keeps) one navigation intent for a document and requested page identity.
     * Repeating the same request is deliberately a no-op; a different requested page is a new
     * explicit navigation even when the composable instance remains alive.
     */
    fun setNavigationIntent(documentKey: String, pageId: String) {
        if (this.documentKey != documentKey) {
            this.documentKey = documentKey
            knownPageIds = emptyList()
            anchor = null
            navigationConsumed = false
        }
        if (requestedPageId != pageId) {
            requestedPageId = pageId
            navigationConsumed = false
        }
    }

    /**
     * Records the current first-visible page only for the page list that the coordinator has
     * already reconciled. This prevents a reordered/deleted list's transient index from replacing
     * the old page-ID anchor before [reconcile] has selected its replacement.
     */
    fun observe(pageIds: List<String>, index: Int, offset: Int) {
        if (pageIds != knownPageIds) return
        val pageId = pageIds.getOrNull(index) ?: return
        anchor = Anchor(pageId = pageId, index = index, offset = offset.coerceAtLeast(0))
    }

    /**
     * Reconciles a new page-ID sequence. Metadata-only updates have the same sequence and return
     * no scroll command. Reorders retain the page ID and offset. If the anchored page was deleted,
     * the old index is clamped to the nearest remaining page and its offset is reset.
     */
    fun reconcile(pageIds: List<String>): PdfReadAnchorScroll? {
        if (pageIds == knownPageIds) return null

        val oldPageIds = knownPageIds
        val oldAnchor = anchor
        var result: PdfReadAnchorScroll? = null

        if (!navigationConsumed && requestedPageId != null) {
            val requestedIndex = pageIds.indexOf(requestedPageId)
            if (requestedIndex >= 0) {
                navigationConsumed = true
                result = PdfReadAnchorScroll(requestedIndex, 0)
                anchor = Anchor(requestedPageId!!, requestedIndex, 0)
            } else if (pageIds.isNotEmpty() && oldPageIds.isNotEmpty()) {
                // A non-empty, settled document that does not contain the requested identity has
                // no navigation target. Consume the invalid request rather than retrying on every
                // later insertion/reorder.
                navigationConsumed = true
            }
        }

        if (result == null && oldPageIds.isNotEmpty() && oldAnchor != null && pageIds.isNotEmpty()) {
            val retainedIndex = pageIds.indexOf(oldAnchor.pageId)
            val index = if (retainedIndex >= 0) {
                retainedIndex
            } else {
                oldAnchor.index.coerceIn(pageIds.indices)
            }
            val offset = if (retainedIndex >= 0) oldAnchor.offset else 0
            result = PdfReadAnchorScroll(index, offset)
            anchor = Anchor(pageIds[index], index, offset)
        }

        knownPageIds = pageIds.toList()
        return result
    }
}
