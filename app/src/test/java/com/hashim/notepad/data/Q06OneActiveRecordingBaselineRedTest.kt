package com.hashim.notepad.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitAll
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Baseline-compatible regression: c521e02 inserts a second active row and rejects neither call.
 * This class intentionally uses the existing createAudioRecording API so the baseline can compile
 * and produce the real pre-fix failure; it does not exercise microphone hardware.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class Q06OneActiveRecordingBaselineRedTest {
    @Test
    fun differentNotebooksCannotCreateASecondActiveRecording() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseName = "q06-one-active-${System.nanoTime()}.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        try {
            val firstNotebook = repo.createNotebook("First", null)
            val secondNotebook = repo.createNotebook("Second", null)
            repo.createAudioRecording("q06-first", firstNotebook, "First lecture")

            val rejected = runCatching {
                repo.createAudioRecording("q06-second", secondNotebook, "Second lecture")
            }.isFailure

            assertTrue("a different notebook must be rejected while the first is active", rejected)
            assertEquals(1, repo.activeAudioRecordings().size)
            assertEquals(firstNotebook, repo.activeAudioRecordings().single().notebookId)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun repeatedCreationOfTheSameSessionIsIdempotent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseName = "q06-same-id-${System.nanoTime()}.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebook = repo.createNotebook("Lecture", null)
            repo.createAudioRecording("q06-repeat", notebook, "Lecture")
            repo.createAudioRecording("q06-repeat", notebook, "Lecture")

            assertEquals(1, repo.activeAudioRecordings().size)
            assertEquals("q06-repeat", repo.activeAudioRecordings().single().id)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun concurrentDifferentNotebookStartsLeaveOneActiveOwner() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val databaseName = "q06-concurrent-${System.nanoTime()}.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        try {
            val firstNotebook = repo.createNotebook("First", null)
            val secondNotebook = repo.createNotebook("Second", null)
            val outcomes = listOf(
                async(Dispatchers.Default) {
                    runCatching { repo.createAudioRecording("q06-concurrent-a", firstNotebook, "First") }.isSuccess
                },
                async(Dispatchers.Default) {
                    runCatching { repo.createAudioRecording("q06-concurrent-b", secondNotebook, "Second") }.isSuccess
                },
            ).awaitAll()

            assertEquals(1, outcomes.count { it })
            assertEquals(1, repo.activeAudioRecordings().size)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }
}
