package com.hashim.notepad.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class PdfSelectionCopyPolicyTest {
    @Test
    fun copyPreservesSelectedUnicodeVerbatim() {
        val selected = "e\u0301 — مُلْك\u200D📚\n"

        assertEquals(selected, PdfSelectionCopyPolicy.copyableText(selected))
    }

    @Test
    fun emptySelectionIsNotCopyable() {
        assertNull(PdfSelectionCopyPolicy.copyableText(""))
    }

    @Test
    fun appFeedbackStopsAtAndroid13ClipboardOverlayBoundary() {
        assertTrue(PdfSelectionCopyPolicy.shouldShowAppFeedback(32))
        assertFalse(PdfSelectionCopyPolicy.shouldShowAppFeedback(33))
        assertFalse(PdfSelectionCopyPolicy.shouldShowAppFeedback(35))
    }

    @Test
    fun pageSelectionFeedbackDistinguishesEmptyText() {
        assertEquals("Page text selected", PdfSelectionCopyPolicy.pageSelectionFeedback(true))
        assertEquals("No selectable text on this page", PdfSelectionCopyPolicy.pageSelectionFeedback(false))
    }
}
