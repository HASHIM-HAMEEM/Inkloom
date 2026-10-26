package com.hashim.notepad.data

import android.app.Application
import android.content.ContentValues
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.pdf.OcrBox
import com.hashim.notepad.pdf.PdfOcrWorker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * Q11 uses the real repository and SQLite helper rather than a copied policy model. Native PDFium
 * rendering remains a separate device gate; this fixture proves durable source authority at the
 * persistence, worker acceptance boundary, search, and export-snapshot seams.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReviewQ11OcrSourceBindingHostTest {
    private lateinit var context: Application
    private lateinit var repo: NotePadRepository
    private lateinit var databaseName: String
    private lateinit var oldFile: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        databaseName = "q11-${UUID.randomUUID()}.db"
        repo = NotePadRepository(context, databaseName)
        oldFile = File(context.cacheDir, "q11-${UUID.randomUUID()}.pdf").apply { writeText("old-pdf-bytes") }
    }

    @After
    fun tearDown() {
        repo.helper.close()
        context.deleteDatabase(databaseName)
        oldFile.delete()
    }

    @Test
    fun changedSameIdSourceCannotExposeOrCompareOldOcrAndCasRejectsLateCandidate() = runBlocking {
        assertEquals(1, repo.helper.readableDatabase.rawQuery("pragma foreign_keys", null).use { it.moveToFirst(); it.getInt(0) })
        val oldSha = "sha-old"
        val newSha = "sha-new"
        val asset = Asset("q11-asset", "pdf", oldFile.absolutePath, oldFile.length(), oldSha, 1, "fixture.pdf")
        val notebookId = repo.createPdfNotebook("Q11 source binding", asset, listOf(595f to 842f), null)
        val page = repo.pages(notebookId).first().single()
        val oldWord = OcrWord(page.id, 0, "old transcript", 20f, 30f, 160f, 48f, 96f)

        // The public production write resolves the current asset and persists its exact identity.
        repo.replaceOcrWords(page.id, listOf(oldWord), "eng")
        assertEquals("old transcript", repo.ocrWords(page.id, oldSha, 0).single().text)
        assertEquals("old transcript", repo.pdfExportSnapshot(notebookId).pages.single().ocrWords.single().text)

        // Sync-style same-ID mutation changes bytes/revision without changing the page id.
        repo.helper.writableDatabase.update(
            "assets",
            ContentValues().apply { put("sha256", newSha) },
            "id = ?",
            arrayOf(asset.id),
        )
        assertTrue(repo.ocrWords(page.id, newSha, 0).isEmpty())
        assertTrue(repo.pdfExportSnapshot(notebookId).pages.single().ocrWords.isEmpty())
        assertTrue(repo.search("old transcript").none { it.source == "ocr" })

        // A candidate rendered from the old revision loses the final CAS race and leaves old rows
        // untouched but inactive. It cannot silently win by comparing against old quality.
        val lateOldCandidate = listOf(OcrWord(page.id, 0, "late old", 20f, 30f, 100f, 48f, 99f))
        assertFalse(repo.replaceOcrWordsIfSource(page.id, oldSha, 0, lateOldCandidate, "eng"))
        assertTrue(repo.ocrWords(page.id, newSha, 0).isEmpty())
        assertEquals("old transcript", repo.ocrWords(page.id, oldSha, 0).single().text)

        // The shorter new-source candidate is evaluated with no old-source baseline and is accepted
        // atomically under the new SHA/page index.
        val shorterNewCandidate = listOf(OcrWord(page.id, 0, "new", 20f, 30f, 70f, 48f, 35f))
        assertTrue(repo.replaceOcrWordsIfSource(page.id, newSha, 0, shorterNewCandidate, "eng"))
        assertEquals("new", repo.ocrWords(page.id, newSha, 0).single().text)
        assertTrue(repo.pdfExportSnapshot(notebookId).pages.single().ocrWords.single().text == "new")
        assertTrue(repo.search("old transcript").none { it.source == "ocr" })
        assertTrue(repo.search("new").any { it.source == "ocr" })

        // Empty/weak same-source attempts are rejected before the destructive replacement boundary,
        // so accepted content survives exactly as the worker's failure/preserved paths require.
        val acceptedNewWords = repo.ocrWords(page.id, newSha, 0)
        assertFalse(
            PdfOcrWorker.shouldPersistCandidate(
                embeddedText = "",
                existingWords = acceptedNewWords,
                candidate = emptyList(),
                language = "eng",
                embeddedNeedsOcr = true,
            ),
        )
        assertFalse(
            PdfOcrWorker.shouldPersistCandidate(
                embeddedText = "",
                existingWords = acceptedNewWords,
                candidate = listOf(OcrBox("weak", 20, 30, 70, 48, 1f)),
                language = "eng",
                embeddedNeedsOcr = true,
                candidateInPageCoordinates = listOf(OcrBox("weak", 20, 30, 70, 48, 1f)),
            ),
        )
        assertEquals("new", repo.ocrWords(page.id, newSha, 0).single().text)
        assertEquals("new", repo.pdfExportSnapshot(notebookId).pages.single().ocrWords.single().text)
    }

    @Test
    fun currentVersionNineteenMigrationAddsNullableIdentityWithoutInventingLegacyProvenance() {
        val name = "q11-v19-${UUID.randomUUID()}.db"
        context.openOrCreateDatabase(name, 0, null).use { db ->
            db.execSQL("create table pdf_marks (id text primary key)")
            // Real v19 databases also contain pages; v21 adds indexes on its existing columns.
            db.execSQL("create table pages (id text primary key, notebook_id text, sort_key real, deleted_at integer, kind text)")
            db.execSQL(
                "create table ocr_words (page_id text not null, word_index integer not null, text text not null, left_pt real not null, top_pt real not null, right_pt real not null, bottom_pt real not null, confidence real not null, primary key(page_id, word_index))",
            )
            db.execSQL(
                "create table recognition (id text primary key, page_id text not null, source text not null, language text, text text not null, updated_at integer not null)",
            )
            db.execSQL("insert into ocr_words values ('legacy-page', 0, 'legacy', 1, 2, 3, 4, 50)")
            db.version = 19 // v48's actual pre-Q11 database version; not the older review fixture version.
        }

        val upgraded = NotePadDb(context, name).writableDatabase
        try {
            assertEquals(NotePadDb.VERSION, upgraded.version)
            assertTrue(columnExists(upgraded, "ocr_words", "source_sha"))
            assertTrue(columnExists(upgraded, "ocr_words", "pdf_page_index"))
            assertTrue(columnExists(upgraded, "recognition", "source_sha"))
            assertTrue(columnExists(upgraded, "recognition", "pdf_page_index"))
            upgraded.rawQuery("select source_sha, pdf_page_index from ocr_words where page_id = 'legacy-page'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
                assertTrue(c.isNull(1))
            }
        } finally {
            upgraded.close()
            context.deleteDatabase(name)
        }
    }

    private fun columnExists(db: android.database.sqlite.SQLiteDatabase, table: String, column: String): Boolean =
        db.rawQuery("pragma table_info($table)", null).use { c ->
            while (c.moveToNext()) if (c.getString(1) == column) return@use true
            false
        }
}
