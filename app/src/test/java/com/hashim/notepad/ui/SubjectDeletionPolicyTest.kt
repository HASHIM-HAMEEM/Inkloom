package com.hashim.notepad.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class SubjectDeletionPolicyTest {
    @Test
    fun emptySubjectStillGetsAnExplicitWarning() {
        val copy = subjectDeleteConfirmationCopy(0)

        assertTrue(copy.contains("empty"))
        assertTrue(copy.contains("only the subject"))
        assertTrue(copy.contains("nothing else is deleted"))
    }

    @Test
    fun oneNotebookCopyNamesPreservedContentAndAllNoSubjectDestination() {
        val copy = subjectDeleteConfirmationCopy(1)

        assertTrue(copy.contains("1 notebook"))
        assertTrue(copy.contains("pages, assets, and recordings"))
        assertTrue(copy.contains("All (No subject)"))
    }

    @Test
    fun manyNotebookCopyUsesTheActualCount() {
        val copy = subjectDeleteConfirmationCopy(7)

        assertTrue(copy.contains("7 notebooks"))
        assertTrue(copy.contains("only the subject"))
        assertTrue(copy.contains("All (No subject)"))
    }
}
