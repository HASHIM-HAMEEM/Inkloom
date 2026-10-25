package com.hashim.notepad.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.data.Asset
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.OcrWord
import com.hashim.notepad.pdf.FilePdfOcrManualRepairStore
import com.hashim.notepad.pdf.PdfOcrSourceToken
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Actual PDFBox fixture -> SQLite -> shared initial-reader/sidebar search -> PDFium geometry. */
@RunWith(AndroidJUnit4::class)
class ReviewQ11MultiAssetSearchInstrumentedTest {
    @Test
    fun nativeSearchRoutesAppendedPdfAndManualOcrWithoutUsingFirstSource() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PDFBoxResourceLoader.init(context)
        val database = "q11-native-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, database)
        val files = mutableListOf<File>()
        fun makeSource(title: String): Asset {
            val file = File(context.cacheDir, "$title-${UUID.randomUUID()}.pdf")
            files += file
            PDDocument().use { document ->
                repeat(2) { index ->
                    val page = PDPage()
                    document.addPage(page)
                    PDPageContentStream(document, page).use { content ->
                        content.beginText()
                        content.setFont(PDType1Font.HELVETICA, 18f)
                        content.newLineAtOffset(50f, 720f)
                        content.showText("$title native needle $index")
                        content.endText()
                    }
                }
                document.save(file)
            }
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            return Asset(id = UUID.randomUUID().toString(), kind = "pdf", localPath = file.absolutePath,
                byteSize = file.length(), sha256 = sha, pageCount = 2, name = "$title.pdf")
        }
        try {
            val first = makeSource("first")
            val second = makeSource("second")
            val notebook = repo.createPdfNotebook("Q11 two native PDFs", first, listOf(612f to 792f, 612f to 792f), null)
            repo.addPdfPages(notebook, second, listOf(612f to 792f, 612f to 792f))
            val pages = repo.pages(notebook).first()
            val secondPage = pages.single { it.assetId == second.id && it.pdfPageIndex == 1 }
            val nativeHits = searchPageSidebar(context, repo, first.id, pages, emptyList(), "second native needle 1")
            assertEquals(secondPage.id, nativeHits.single().pageId)
            assertEquals(pages.indexOfFirst { it.id == secondPage.id }, nativeHits.single().pageIndex)
            assertTrue("Native geometry must come from the second PDF", nativeHits.single().rects.isNotEmpty())

            val repair = listOf(OcrWord(secondPage.id, 0, "secondocrneedle", 52f, 88f, 184f, 110f, 96f))
            assertTrue(repo.replaceOcrWordsIfSource(secondPage.id, second.sha256, 1, repair, "eng"))
            FilePdfOcrManualRepairStore(context).recordAccepted(secondPage.id, PdfOcrSourceToken(second.id, second.sha256, 1), repair)
            val ocrHits = searchPageSidebar(context, repo, first.id, pages, emptyList(), "secondocrneedle")
            assertEquals(secondPage.id, ocrHits.single().pageId)
            assertEquals(pages.indexOfFirst { it.id == secondPage.id }, ocrHits.single().pageIndex)
            assertEquals(52f, ocrHits.single().rects.first().left, 0.01f)
            assertEquals(88f, ocrHits.single().rects.first().top, 0.01f)
            val originalHits = searchPageSidebar(context, repo, first.id, pages, emptyList(), "first native needle 0")
            assertEquals(pages.first { it.assetId == first.id && it.pdfPageIndex == 0 }.id, originalHits.single().pageId)
            assertEquals(0, originalHits.single().pageIndex)
        } finally {
            repo.helper.close()
            context.deleteDatabase(database)
            files.forEach { it.delete() }
        }
    }
}
