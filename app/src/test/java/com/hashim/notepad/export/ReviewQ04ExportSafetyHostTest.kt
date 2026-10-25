package com.hashim.notepad.export

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/** Real exporter fail-closed paths. Native PDF drawing/raster fidelity is a separate device gate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ04ExportSafetyHostTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var databaseName: String
    private lateinit var title: String

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        title = "q04-host-${UUID.randomUUID()}"
        databaseName = "$title.db"
        repo = NotePadRepository(context, databaseName)
    }

    @After fun cleanup() {
        repo.helper.close()
        context.deleteDatabase(databaseName)
        File(context.cacheDir, "exports").listFiles()?.filter { it.name.startsWith(title) }?.forEach { it.delete() }
    }

    @Test fun selectedOcrTextThatFallbackCannotPreserveFailsBeforePublishing() = runBlocking {
        val notebook = repo.createNotebook("OCR fallback contract", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        repo.helper.writableDatabase.execSQL(
            "insert into ocr_words(page_id, word_index, text, left_pt, top_pt, right_pt, bottom_pt, confidence) values (?, 0, ?, 10, 10, 60, 30, 90)",
            arrayOf<Any?>(page, "private OCR text"),
        )
        var enteredProtection = false
        var exitedProtection = false
        val protector = object : ExportSourceProtector {
            override suspend fun <T> withProtectedSources(paths: Set<String>, block: suspend () -> T): T {
                enteredProtection = true
                try { return block() } finally { exitedProtection = true }
            }
        }
        val exporter = PdfExporter(context, repo, protector, primaryExporter = PdfExportBackend { _, _, _, _ -> error("forced primary failure") })
        val failure = runCatching { exporter.exportNotebook(notebook, title, PdfExportOptions(pageRange = 0..0, includeText = true)) }.exceptionOrNull()
        assertTrue("Unsupported OCR must produce an explicit refusal", failure is IllegalStateException)
        assertTrue(failure?.message.orEmpty().contains("cannot preserve OCR"))
        assertTrue(enteredProtection)
        assertTrue("Protection is released on failure", exitedProtection)
        assertNoOutput()
    }

    @Test fun excludedImportedAnnotationsCannotTurnIntoBroaderFallbackOutput() = runBlocking {
        val notebook = repo.createNotebook("annotation exclusion contract", null)
        repo.addPage(notebook, PageKind.PDF)
        val exporter = PdfExporter(context, repo, primaryExporter = PdfExportBackend { _, _, _, _ -> error("forced primary failure") })
        val failure = runCatching { exporter.exportNotebook(notebook, title, PdfExportOptions(pageRange = 0..0, includeMarks = false)) }.exceptionOrNull()
        assertTrue("Fallback must fail closed before trying native PDF decoding", failure is IllegalStateException)
        assertTrue(failure?.message.orEmpty().contains("cannot remove imported PDF annotations"))
        assertNoOutput()
    }

    @Test fun cancelledPrimaryExportDoesNotRunFallback() = runBlocking {
        val notebook = repo.createNotebook("cancelled export", null)
        repo.addPage(notebook, PageKind.BLANK)
        var enteredFallback = false
        val protector = object : ExportSourceProtector {
            override suspend fun <T> withProtectedSources(paths: Set<String>, block: suspend () -> T): T {
                enteredFallback = true
                return block()
            }
        }
        val exporter = PdfExporter(context, repo, protector, primaryExporter = PdfExportBackend { _, _, _, _ -> throw CancellationException("cancelled by user") })
        val failure = runCatching { exporter.exportNotebook(notebook, title) }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertFalse("Cancellation is not a reason to generate another file", enteredFallback)
        assertNoOutput()
    }

    @Test fun sameTitleExportsReceiveDifferentTemporaryAndResultPaths() {
        val dir = File(context.cacheDir, "exports")
        val first = allocatePdfOutputFiles(dir, title)
        val second = allocatePdfOutputFiles(dir, title)
        assertNotEquals(first.temporary.canonicalPath, second.temporary.canonicalPath)
        assertNotEquals(first.result.canonicalPath, second.result.canonicalPath)
        assertNotEquals(first.temporary.canonicalPath, first.result.canonicalPath)
        assertEquals(dir.canonicalPath, first.result.parentFile?.canonicalPath)
    }

    private fun assertNoOutput() {
        assertTrue("Refused/cancelled export must leave no published or partial output", File(context.cacheDir, "exports").listFiles()?.none { it.name.startsWith(title) } != false)
    }
}
