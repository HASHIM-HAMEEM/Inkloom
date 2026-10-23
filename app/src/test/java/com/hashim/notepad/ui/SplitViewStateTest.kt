package com.hashim.notepad.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SplitViewStateTest {
    @Test
    fun dividerSnapsToTheNearestThirdHalfOrTwoThirds() {
        assertEquals(0.33f, snapSplitDividerRatio(0.29f), 0f)
        assertEquals(0.5f, snapSplitDividerRatio(0.56f), 0f)
        assertEquals(0.67f, snapSplitDividerRatio(0.72f), 0f)
    }

    @Test
    fun swappingPanesReversesTheirVisualOrder() {
        assertEquals("left" to "right", splitVisualOrder("left", "right", swapped = false))
        assertEquals("right" to "left", splitVisualOrder("left", "right", swapped = true))
    }

    @Test
    fun pagePositionFollowsNotebookWhenVisualOrderChanges() {
        val positions = mapOf("biology" to "biology-page-7", "notes" to "notes-page-2")
        val (visualLeft, visualRight) = splitVisualOrder("biology", "notes", swapped = true)

        assertEquals("notes-page-2", splitPagePosition(positions, visualLeft))
        assertEquals("biology-page-7", splitPagePosition(positions, visualRight))
    }
}
