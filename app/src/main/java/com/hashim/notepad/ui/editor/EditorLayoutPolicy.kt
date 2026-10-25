package com.hashim.notepad.ui.editor

/** The four edges supported by the draggable editor tool dock. */
enum class EditorToolbarDock { TOP, BOTTOM, START, END }

/** Pixel-space output used by the production Compose positioning code and JVM tests. */
data class EditorToolbarOffset(val x: Int, val y: Int)

/**
 * Small, dependency-free layout policy for editor chrome.
 *
 * The title bar is a sibling layered above the drawing surface. A top dock must therefore
 * start below the title bar rather than at the generic system-bar inset, otherwise the title
 * surface legitimately paints over the complete toolbar on wide screens.
 */
object EditorLayoutPolicy {
    /** Image manipulation owns input; do not show an apparently active pen dock at the same time. */
    fun drawingDockVisible(collapsed: Boolean, imageEditing: Boolean): Boolean =
        !collapsed && !imageEditing

    /**
     * A decode-failed layer is read-only. History navigation may still flush independent typed or
     * image edits, but it must not publish an empty surface over the protected corrupt batch.
     * A dirty ink snapshot is explicitly allowed because it is a real user edit, not the failed
     * load result.
     */
    fun shouldFlushInkBeforeHistory(inkReadOnly: Boolean, hasDirtyInk: Boolean): Boolean =
        !inkReadOnly || hasDirtyInk

    /** Preserve the existing 8dp side margins without forcing a tablet-width bar onto a small phone. */
    fun floatingBarWidthDp(windowWidthDp: Float, preferredWidthDp: Float): Float =
        (windowWidthDp - 16f).coerceAtLeast(1f).coerceAtMost(preferredWidthDp.coerceAtLeast(1f))

    fun safeTopPx(
        systemTopPx: Int,
        headerHeightPx: Int,
        gapPx: Int,
        dock: EditorToolbarDock,
    ): Int = if (dock == EditorToolbarDock.TOP) {
        systemTopPx + headerHeightPx + gapPx
    } else {
        systemTopPx
    }

    fun dockedOffset(
        containerWidthPx: Int,
        containerHeightPx: Int,
        toolbarWidthPx: Int,
        toolbarHeightPx: Int,
        systemTopPx: Int,
        systemBottomPx: Int,
        gapPx: Int,
        headerHeightPx: Int,
        dock: EditorToolbarDock,
        startPageIndicatorClearancePx: Int = 0,
    ): EditorToolbarOffset {
        val maxX = (containerWidthPx - toolbarWidthPx).coerceAtLeast(0)
        val maxY = (containerHeightPx - toolbarHeightPx).coerceAtLeast(0)
        val safeMinY = safeTopPx(systemTopPx, headerHeightPx, gapPx, dock).coerceIn(0, maxY)
        val safeMaxY = (
            containerHeightPx - systemBottomPx - gapPx - startPageIndicatorClearancePx - toolbarHeightPx
        ).coerceIn(safeMinY, maxY)
        val x = when (dock) {
            EditorToolbarDock.TOP, EditorToolbarDock.BOTTOM -> (containerWidthPx - toolbarWidthPx) / 2
            EditorToolbarDock.START -> gapPx.coerceAtMost(maxX)
            EditorToolbarDock.END -> (maxX - gapPx).coerceAtLeast(0)
        }
        val y = when (dock) {
            EditorToolbarDock.TOP -> safeMinY
            EditorToolbarDock.BOTTOM -> safeMaxY
            EditorToolbarDock.START, EditorToolbarDock.END -> (safeMinY + safeMaxY) / 2
        }
        return EditorToolbarOffset(x, y.coerceIn(0, maxY))
    }

    /**
     * Position the compact restore affordance using the same safe area as the full dock.
     * This keeps a collapsed dock reachable when the available height changes (landscape or an
     * IME/keyboard inset) instead of relying on a stale offset.
     */
    fun collapsedRestoreOffset(
        containerWidthPx: Int,
        containerHeightPx: Int,
        controlSizePx: Int,
        systemTopPx: Int,
        systemBottomPx: Int,
        gapPx: Int,
        headerHeightPx: Int,
        dock: EditorToolbarDock,
    ): EditorToolbarOffset = dockedOffset(
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        toolbarWidthPx = controlSizePx,
        toolbarHeightPx = controlSizePx,
        systemTopPx = systemTopPx,
        systemBottomPx = systemBottomPx,
        gapPx = gapPx,
        headerHeightPx = headerHeightPx,
        dock = dock,
    )
}
