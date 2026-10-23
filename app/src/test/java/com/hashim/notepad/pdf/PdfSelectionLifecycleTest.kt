package com.hashim.notepad.pdf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSelectionLifecycleTest {
    @Test
    fun invalidatingSelectionRejectsStaleAsyncResult() {
        val lifecycle = PdfSelectionLoadToken()
        val stale = lifecycle.begin()
        assertTrue(lifecycle.isCurrent(stale))

        lifecycle.invalidate()
        val current = lifecycle.begin()

        assertNotEquals(stale, current)
        assertFalse(lifecycle.isCurrent(stale))
        assertTrue(lifecycle.isCurrent(current))
    }

    @Test
    fun aNewGestureReplacesAnOlderGestureWithoutSaveableState() {
        val lifecycle = PdfSelectionLoadToken()
        val first = lifecycle.begin()
        val second = lifecycle.begin()

        assertFalse(lifecycle.isCurrent(first))
        assertTrue(lifecycle.isCurrent(second))
    }
}
