package com.hashim.notepad.ui

import android.app.Application
import android.content.ContentValues
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.Asset
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.OcrWord
import com.hashim.notepad.pdf.FilePdfOcrManualRepairStore
import com.hashim.notepad.pdf.PdfGeometryText
import com.hashim.notepad.pdf.PdfOcrSourceToken
import com.hashim.notepad.pdf.PdfTextSearchHit
import com.hashim.notepad.pdf.findPdfTextHits
import com.hashim.notepad.pdf.loadPdfTextLayer
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Executes real sidebar grouping, repository source binding, persisted manual authority and
 * canonical search geometry. Only the native PDF text-extraction boundary is injected. This is
 * not PDFium/JNI execution, and the separate Android two-PDF fixture remains a device gate.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReviewQ11MultiAssetSidebarTest {
    @Test
    fun appendedAssetUsesItsOwnFileShaPageIndexAndGlobalHitPosition() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val database = "q11-sidebar-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, database)
        val files = mutableListOf<File>()
        fun source(name: String): Asset {
            val file = File(context.cacheDir, "$name-${UUID.randomUUID()}.pdf")
                .apply { writeText("%PDF-1.7\nsynthetic routing source $name\n%%EOF\n") }
            files += file
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it) }
            return Asset(UUID.randomUUID().toString(), "pdf", file.absolutePath, file.length(), sha, 2, "$name.pdf")
        }
        try {
            val first = source("first")
            val second = source("second")
            val notebookId = repo.createPdfNotebook("Two PDFs", first, listOf(200f to 300f, 200f to 300f), null)
            repo.addPdfPages(notebookId, second, listOf(200f to 300f, 200f to 300f))
            val pages = repo.pages(notebookId).first()
            val firstPage = pages.first { it.assetId == first.id && it.pdfPageIndex == 0 }
            val secondPage = pages.first { it.assetId == second.id && it.pdfPageIndex == 1 }
            val firstWords = listOf(OcrWord(firstPage.id, 0, "first-target", 12f, 21f, 92f, 40f, 95f))
            val secondWords = listOf(OcrWord(secondPage.id, 0, "second-target", 51f, 81f, 151f, 101f, 96f))
            assertTrue(repo.replaceOcrWordsIfSource(firstPage.id, first.sha256, 0, firstWords, "eng"))
            assertTrue(repo.replaceOcrWordsIfSource(secondPage.id, second.sha256, 1, secondWords, "eng"))
            FilePdfOcrManualRepairStore(context).recordAccepted(
                secondPage.id, PdfOcrSourceToken(second.id, second.sha256, 1), secondWords,
            )
            val requests = mutableListOf<PdfSidebarAssetSearchRequest>()
            val route: suspend (PdfSidebarAssetSearchRequest, String, suspend (PdfTextSearchHit) -> Unit) -> Unit =
                { request, query, emit ->
                    requests += request
                    val expected = if (request.assetId == first.id) first else second
                    assertEquals(expected.localPath, request.file.absolutePath)
                    assertTrue(request.pages.all { it.assetId == request.assetId })
                    request.pages.forEach { page ->
                        val index = page.pdfPageIndex!!
                        val words = request.loadOcrWords(page.id, index)
                        val accepted = request.loadManualRepairAccepted(page.id, index, words)
                        if (page.id == secondPage.id && request.sourceRevision == second.sha256) {
                            assertTrue("Fresh durable store must recognize second-source authority", accepted)
                        }
                        val layer = loadPdfTextLayer(
                            context = context, assetId = request.assetId, pageIndex = index,
                            loadOcrWords = { words }, pageHeightPt = page.heightPt,
                            sourceRevision = request.sourceRevision, manualRepairAccepted = accepted,
                            loadEmbeddedText = { PdfGeometryText.order("", emptyList()) },
                        )
                        findPdfTextHits(page.id, index, layer, query).forEach { emit(it) }
                    }
                }
            val secondHits = searchPageSidebar(context, repo, first.id, pages, emptyList(), "second-target", searchAsset = route)
            assertEquals(1, secondHits.size)
            assertEquals(secondPage.id, secondHits.single().pageId)
            assertEquals(pages.indexOfFirst { it.id == secondPage.id }, secondHits.single().pageIndex)
            assertEquals(51f, secondHits.single().rects.first().left, 0f)
            assertEquals(81f, secondHits.single().rects.first().top, 0f)
            assertEquals(setOf(first.sha256, second.sha256), requests.map { it.sourceRevision }.toSet())
            val firstHits = searchPageSidebar(context, repo, first.id, pages, emptyList(), "first-target", searchAsset = route)
            assertEquals(firstPage.id, firstHits.single().pageId)
            assertEquals(0, firstHits.single().pageIndex)

            repo.helper.writableDatabase.update("assets", ContentValues().apply {
                put("sha256", "replacement-second-source")
            }, "id = ?", arrayOf(second.id))
            val staleHits = searchPageSidebar(context, repo, first.id, pages, emptyList(), "second-target", searchAsset = route)
            assertTrue("Changed source must not expose the prior source transcript", staleHits.isEmpty())
            assertTrue(requests.any { it.assetId == second.id && it.sourceRevision == "replacement-second-source" })
            assertFalse(repo.helper.readableDatabase.rawQuery("pragma foreign_key_check", null).use { it.moveToFirst() })
        } finally {
            repo.helper.close()
            context.deleteDatabase(database)
            files.forEach { it.delete() }
        }
    }
}
