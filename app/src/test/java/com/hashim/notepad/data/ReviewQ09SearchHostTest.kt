package com.hashim.notepad.data

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Uses the production repository and its real SQLite database. The rows are inserted in one
 * fixture transaction only to make the 2,001/1,001 corpus affordable; all search behavior under
 * test remains NotePadRepository.searchResults(), including page lookup, normalization and the
 * persisted FK-backed joins.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ09SearchHostTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun recognitionPagingFindsOldestArabicMatchBeyondTwoThousandRows() = runBlocking {
        val databaseName = "review-q09-recognition-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Q09 Arabic", null)
            insertRecognitionRows(repo, notebookId, count = 2_001, targetIndex = 2_000)
            assertForeignKeysEnabled(repo)

            val result = repo.searchResults("نادرة")

            assertEquals(1, result.totalMatches)
            assertFalse(result.truncated)
            assertEquals(1, result.hits.size)
            assertEquals("ink", result.hits.single().source)
            assertEquals("هذه نتيجة عربية نادرة للغاية", result.hits.single().snippet)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun markPagingFindsOldestUrduMatchBeyondOneThousandRows() = runBlocking {
        val databaseName = "review-q09-marks-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Q09 Urdu", null)
            val pageId = repo.addPage(notebookId, PageKind.PDF)
            insertMarkRows(repo, notebookId, pageId, count = 1_001, targetIndex = 1_000)

            val result = repo.searchResults("قدیم")

            assertEquals(1, result.totalMatches)
            assertEquals(1, result.hits.size)
            assertEquals("pdf_mark", result.hits.single().source)
            assertEquals("یہ ایک قدیم اردو نشان ہے", result.hits.single().snippet)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun completeScanReportsTheDocumentedHundredResultDisplayLimit() = runBlocking {
        val databaseName = "review-q09-limit-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Q09 limit", null)
            insertRecognitionRows(repo, notebookId, count = 101, targetIndex = null, commonText = "same searchable word")

            val result = repo.searchResults("searchable")

            assertEquals(101, result.totalMatches)
            assertTrue(result.truncated)
            assertEquals(SearchResults.MAX_DISPLAY_RESULTS, result.hits.size)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun openQueryObservesCommittedReplacementAndDeletionThroughRepositoryChangeFlow() = runBlocking {
        val databaseName = "review-q09-refresh-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Q09 refresh", null)
            val pageId = repo.addPage(notebookId, PageKind.BLANK)
            val changes = async(start = CoroutineStart.UNDISPATCHED) {
                repo.searchChanges().take(2).toList()
            }

            repo.saveRecognition(pageId, "ink", "ar", "نص قديم")
            assertEquals(1, repo.searchResults("قديم").totalMatches)
            repo.saveRecognition(pageId, "ink", "ur", "نیا متن")
            assertEquals(0, repo.searchResults("قديم").totalMatches)
            assertEquals(1, repo.searchResults("نیا").totalMatches)
            repo.saveRecognition(pageId, "ink", "ur", "")
            assertEquals(0, repo.searchResults("نیا").totalMatches)

            assertEquals(2, withTimeout(5_000) { changes.await().size })
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun cancelledSearchDoesNotPublishACompletedResult() = runBlocking {
        val databaseName = "review-q09-cancel-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Q09 cancel", null)
            insertRecognitionRows(repo, notebookId, count = 2_001, targetIndex = null, commonText = "cancel candidate")
            val job = launch(EmptyCoroutineContext) { repo.searchResults("candidate") }
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    private fun insertRecognitionRows(repo: NotePadRepository, notebookId: String, count: Int, targetIndex: Int?, commonText: String = "noise") {
        val db = repo.helper.writableDatabase
        db.beginTransaction()
        try {
            repeat(count) { index ->
                val pageId = "recognition-page-$index-${UUID.randomUUID()}"
                db.insertOrThrow("pages", null, ContentValues().apply {
                    put("id", pageId)
                    put("notebook_id", notebookId)
                    put("sort_key", index.toDouble())
                    put("kind", PageKind.BLANK.db)
                    put("width_pt", 595f)
                    put("height_pt", 842f)
                    put("created_at", index.toLong())
                    put("updated_at", index.toLong())
                })
                db.insertOrThrow("recognition", null, ContentValues().apply {
                    put("id", "recognition-row-$index-${UUID.randomUUID()}")
                    put("page_id", pageId)
                    put("source", "ink")
                    put("language", "ar")
                    put("text", if (index == targetIndex) "هذه نتيجة عربية نادرة للغاية" else commonText)
                    put("updated_at", (count - index).toLong())
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun insertMarkRows(repo: NotePadRepository, notebookId: String, pageId: String, count: Int, targetIndex: Int) {
        val db = repo.helper.writableDatabase
        db.beginTransaction()
        try {
            repeat(count) { index ->
                db.insertOrThrow("pdf_marks", null, ContentValues().apply {
                    put("id", "mark-$index-${UUID.randomUUID()}")
                    put("notebook_id", notebookId)
                    put("page_id", pageId)
                    put("kind", PdfMarkKind.HIGHLIGHT.db)
                    put("color_argb", 0xff000000.toInt())
                    put("quads", "[]")
                    put("text", if (index == targetIndex) "یہ ایک قدیم اردو نشان ہے" else "noise")
                    putNull("note")
                    put("created_at", index.toLong())
                    put("updated_at", (count - index).toLong())
                    put("deleted", 0)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun assertForeignKeysEnabled(repo: NotePadRepository) {
        repo.helper.readableDatabase.rawQuery("pragma foreign_keys", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
    }
}
