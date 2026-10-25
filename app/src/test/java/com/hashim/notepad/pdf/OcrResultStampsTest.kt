package com.hashim.notepad.pdf

import com.hashim.notepad.data.OcrWord
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OcrResultStampsTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun words() = listOf(OcrWord("p", 0, "کتاب", 20f, 40f, 100f, 55f, 90f))

    @Test fun acceptedResultSurvivesReopenAndMatchesOnlyExactRevision() {
        val store = OcrResultStamps(temporary.root)
        store.record("p", "source-hash", 2, "urd", "complete", words())
        val reopened = OcrResultStamps(temporary.root)
        assertTrue(reopened.isCurrent("p", "source-hash", 2, "urd", words()))
        assertFalse(reopened.isCurrent("p", "changed-source", 2, "urd", words()))
        assertFalse(reopened.isCurrent("p", "source-hash", 3, "urd", words()))
        assertFalse(reopened.isCurrent("p", "source-hash", 2, "ara", words()))
        assertFalse(reopened.isCurrent("p", "source-hash", 2, "urd", words().map { it.copy(top = 41f) }))
        assertEquals("complete", reopened.state("p"))
    }

    @Test fun emptyFailedAndPreservedAttemptsKeepAcceptedWordsFingerprint() {
        val store = OcrResultStamps(temporary.root)
        val saved = words()
        store.record("p", "source", 0, "urd", "complete", saved)
        listOf("empty", "failed", "preserved").forEach { state ->
            store.record("p", "source", 0, "urd", state, message = "Retained")
            assertTrue(store.isCurrent("p", "source", 0, "urd", saved))
            assertEquals(state, store.state("p"))
        }
        assertEquals("کتاب", saved.single().text)
    }

    @Test fun missingOrCorruptStampNeverMakesLegacyWordsCurrent() {
        val store = OcrResultStamps(temporary.root)
        val saved = words()
        assertFalse(store.isCurrent("p", "source", 0, "urd", saved))
        store.record("p", "source", 0, "urd", "complete", saved)
        temporary.root.listFiles()!!.single().writeText("broken json")
        assertFalse(store.isCurrent("p", "source", 0, "urd", saved))
        assertEquals("کتاب", saved.single().text)
    }

    @Test fun unacceptedAttemptAndPathLikePageIdCannotClaimAcceptedRevision() {
        val store = OcrResultStamps(temporary.root)
        store.record("../page", "source", 0, "urd", "empty")
        assertFalse(store.isCurrent("../page", "source", 0, "urd", words()))
        assertEquals(1, temporary.root.listFiles()!!.size)
        assertTrue(temporary.root.listFiles()!!.single().parentFile == temporary.root)
        assertFalse(File(temporary.root.parentFile, "page.json").exists())
    }
}
