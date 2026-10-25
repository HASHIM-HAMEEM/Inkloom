package com.hashim.notepad.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorLayoutPolicyTest {
    @Test
    fun imageEditingHidesThePenDockWithoutChangingCollapsedPreference() {
        assertTrue(EditorLayoutPolicy.drawingDockVisible(collapsed = false, imageEditing = false))
        assertEquals(false, EditorLayoutPolicy.drawingDockVisible(collapsed = false, imageEditing = true))
        assertEquals(false, EditorLayoutPolicy.drawingDockVisible(collapsed = true, imageEditing = false))
        assertEquals(false, EditorLayoutPolicy.drawingDockVisible(collapsed = true, imageEditing = true))
    }

    @Test
    fun readOnlyHistoryNavigationSkipsCorruptInkButAllowsARealDirtyInkSnapshot() {
        assertEquals(false, EditorLayoutPolicy.shouldFlushInkBeforeHistory(inkReadOnly = true, hasDirtyInk = false))
        assertTrue(EditorLayoutPolicy.shouldFlushInkBeforeHistory(inkReadOnly = true, hasDirtyInk = true))
        assertTrue(EditorLayoutPolicy.shouldFlushInkBeforeHistory(inkReadOnly = false, hasDirtyInk = false))
    }

    @Test
    fun floatingImageActionsNeverOverflowNarrowWindows() {
        listOf(280f, 320f, 360f, 411f, 840f).forEach { window ->
            val width = EditorLayoutPolicy.floatingBarWidthDp(window, 360f)
            assertTrue(width > 0f)
            assertTrue(width <= window - 16f)
            assertTrue(width <= 360f)
        }
    }

    @Test
    fun topDockStartsBelowTitleChrome() {
        assertEquals(
            92,
            EditorLayoutPolicy.safeTopPx(
                systemTopPx = 24,
                headerHeightPx = 56,
                gapPx = 12,
                dock = EditorToolbarDock.TOP,
            ),
        )
        assertEquals(
            24,
            EditorLayoutPolicy.safeTopPx(
                systemTopPx = 24,
                headerHeightPx = 56,
                gapPx = 12,
                dock = EditorToolbarDock.BOTTOM,
            ),
        )
    }

    @Test
    fun wideTopDockIsVisibleBelowFullWidthHeader() {
        val position = EditorLayoutPolicy.dockedOffset(
            containerWidthPx = 1280,
            containerHeightPx = 800,
            toolbarWidthPx = 540,
            toolbarHeightPx = 52,
            systemTopPx = 24,
            systemBottomPx = 0,
            gapPx = 12,
            headerHeightPx = 56,
            dock = EditorToolbarDock.TOP,
        )
        assertEquals(370, position.x)
        assertEquals(92, position.y)
        assertTrue(position.y >= 24 + 56 + 12)
    }

    @Test
    fun everyDockIsClampedInsideTheWindow() {
        val docks = listOf(
            EditorToolbarDock.TOP,
            EditorToolbarDock.BOTTOM,
            EditorToolbarDock.START,
            EditorToolbarDock.END,
        )
        docks.forEach { dock ->
            val position = EditorLayoutPolicy.dockedOffset(
                containerWidthPx = 360,
                containerHeightPx = 740,
                toolbarWidthPx = 336,
                toolbarHeightPx = 52,
                systemTopPx = 24,
                systemBottomPx = 20,
                gapPx = 12,
                headerHeightPx = 56,
                dock = dock,
                startPageIndicatorClearancePx = if (dock == EditorToolbarDock.START) 64 else 0,
            )
            assertTrue("x for $dock", position.x in 0..24)
            assertTrue("y for $dock", position.y in 0..688)
        }
    }

    @Test
    fun collapsedRestoreControlStaysReachableInKeyboardSizedWindow() {
        val position = EditorLayoutPolicy.collapsedRestoreOffset(
            containerWidthPx = 411,
            containerHeightPx = 420,
            controlSizePx = 48,
            systemTopPx = 24,
            systemBottomPx = 18,
            gapPx = 12,
            headerHeightPx = 56,
            dock = EditorToolbarDock.BOTTOM,
        )

        assertEquals(181, position.x)
        assertEquals(342, position.y)
        assertTrue(position.y + 48 <= 420 - 18)
    }

    @Test
    fun collapsedRestoreControlClearsHeaderOnTopDock() {
        val position = EditorLayoutPolicy.collapsedRestoreOffset(
            containerWidthPx = 891,
            containerHeightPx = 411,
            controlSizePx = 48,
            systemTopPx = 24,
            systemBottomPx = 0,
            gapPx = 12,
            headerHeightPx = 56,
            dock = EditorToolbarDock.TOP,
        )

        assertEquals(421, position.x)
        assertEquals(92, position.y)
        assertTrue(position.y >= 24 + 56 + 12)
    }
}
