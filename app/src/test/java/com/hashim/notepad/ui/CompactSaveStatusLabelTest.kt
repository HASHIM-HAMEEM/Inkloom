package com.hashim.notepad.ui

import com.hashim.notepad.data.SavePhase
import com.hashim.notepad.data.SaveState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactSaveStatusLabelTest {
    @Test
    fun shortRestingStatusKeepsPagePositionWithoutCrowdingThePhoneTitle() {
        assertEquals("Ready · 1/3", compactSaveStatusLabel(SaveState("page"), pageLabel = "Page 1 of 3"))
        assertEquals("Saved · 2/3", compactSaveStatusLabel(SaveState("page", phase = SavePhase.SAVED), pageLabel = "Page 2 of 3"))
    }

    @Test
    fun pendingSavingAndRetryTakePriorityWhileFullSemanticsKeepPageAndFailure() {
        assertEquals("Pending", compactSaveStatusLabel(SaveState("page", phase = SavePhase.DIRTY, pending = true), pageLabel = "Page 2 of 3"))
        assertEquals("Saving…", compactSaveStatusLabel(SaveState("page", phase = SavePhase.SAVING, pending = true), pageLabel = "Page 2 of 3"))
        val failed = SaveState("page", phase = SavePhase.FAILED, pending = true, errorMessage = "disk full")
        assertEquals("Retry save", compactSaveStatusLabel(failed, pageLabel = "Page 2 of 3"))
        val semantic = saveStatusSemanticLabel(failed, pageLabel = "Page 2 of 3")
        assertTrue(semantic.contains("Page 2 of 3"))
        assertTrue(semantic.contains("Save failed · Retry"))
        assertTrue(semantic.contains("disk full"))
    }
}
