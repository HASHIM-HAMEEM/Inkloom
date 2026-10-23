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
}
