package com.hashim.notepad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.junit.Assert.*
import org.junit.Test

class LibraryModalStateTest {
    @Test fun aCommandCanBeClaimedByOnlyOneComposition() {
        val mailbox = LibraryActionMailbox()
        mailbox.issue(LibraryAction.IMPORT)
        val request = mailbox.pending!!
        assertTrue(mailbox.consume(request))
        assertFalse(mailbox.consume(request))
        assertNull(mailbox.pending)
    }
    @Test fun latestRequestReplacesPreviousWithoutQueueingIt() {
        val mailbox = LibraryActionMailbox()
        mailbox.issue(LibraryAction.ADD)
        val first = mailbox.pending!!
        mailbox.issue(LibraryAction.NEW_SUBJECT)
        val second = mailbox.pending!!
        assertFalse(mailbox.consume(first))
        assertTrue(mailbox.consume(second))
        assertFalse(mailbox.consume(first))
    }
    @Test fun returningToLibraryDoesNotReplayConsumedRequests() {
        val mailbox = LibraryActionMailbox()
        LibraryAction.entries.forEach { action ->
            mailbox.issue(action)
            val old = mailbox.pending!!
            assertTrue(mailbox.consume(old))
            repeat(5) { assertFalse(mailbox.consume(old)) }
            assertNull(mailbox.pending)
        }
    }
    @Test fun aNewTapOfTheSameActionStillWorks() {
        val mailbox = LibraryActionMailbox()
        mailbox.issue(LibraryAction.ADD)
        val first = mailbox.pending!!
        assertTrue(mailbox.consume(first))
        mailbox.issue(LibraryAction.ADD)
        val second = mailbox.pending!!
        assertNotEquals(first.id, second.id)
        assertTrue(mailbox.consume(second))
    }
    @Test fun plainNavigationCancelsAnUnconsumedCommand() {
        val mailbox = LibraryActionMailbox()
        mailbox.issue(LibraryAction.IMPORT)
        val request = mailbox.pending!!
        mailbox.clear()
        assertFalse(mailbox.consume(request))
    }
    @Test fun openingSubjectReplacesAddToLibraryRatherThanStacking() {
        val state = LibraryModalState()
        var add by state.flag(LibraryModal.ADD)
        var subject by state.flag(LibraryModal.CREATE_SUBJECT)
        add = true
        subject = true
        assertFalse(add)
        assertTrue(subject)
        subject = false
        assertFalse(add)
        assertNull(state.active)
    }
    @Test fun importDetailsReplacesEveryPreviousPanel() {
        val state = LibraryModalState()
        var add by state.flag(LibraryModal.ADD)
        var subject by state.flag(LibraryModal.CREATE_SUBJECT)
        var imports by state.flag(LibraryModal.IMPORT_DETAILS)
        add = true; subject = true; imports = true
        assertFalse(add); assertFalse(subject); assertTrue(imports)
        imports = false
        assertNull(state.active)
    }
    @Test fun closingAnOldParentDoesNotDismissItsReplacement() {
        val state = LibraryModalState()
        var parent by state.value<String>(LibraryModal.SUBJECT_ACTIONS)
        var child by state.value<String>(LibraryModal.RENAME_SUBJECT)
        parent = "subject-a"
        child = "subject-a"
        parent = null
        assertEquals("subject-a", child)
        child = null
        assertNull(parent)
        assertNull(state.active)
    }
    @Test fun delayedCreationCannotDismissANewerDialogOfTheSameKind() {
        val state = LibraryModalState()
        var subject by state.flag(LibraryModal.CREATE_SUBJECT)
        subject = true
        val oldToken = state.token
        subject = false; subject = true
        state.dismissToken(oldToken)
        assertTrue(subject)
        state.dismissToken(state.token)
        assertNull(state.active)
    }
    @Test fun navigationClearsAllPanelPayloads() {
        val state = LibraryModalState()
        var actions by state.value<String>(LibraryModal.NOTEBOOK_ACTIONS)
        var imports by state.flag(LibraryModal.IMPORT_DETAILS)
        actions = "pdf-a"
        state.clear()
        assertNull(actions); assertFalse(imports); assertNull(state.active)
    }
}
