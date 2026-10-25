package com.hashim.notepad.pdf

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.data.Asset
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.OcrWord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/** Native PDFium/Tesseract fixture; host tests do not substitute a copied OCR/search model. */
@RunWith(AndroidJUnit4::class)
class ReviewQ14ExtractedOcrInstrumentedTest {
    @Test
    fun extractedScannedPageKeepsOcrGeometryAndLibrarySearch() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context: Context = instrumentation.targetContext
        val databaseName = "review-q14-ocr-${UUID.randomUUID()}.db"
        val input = File(context.cacheDir, "review-q14-scanned-${UUID.randomUUID()}.pdf")
        instrumentation.context.assets.open("scanned-english.pdf").use { source ->
            input.outputStream().use(source::copyTo)
        }
        val repository = NotePadRepository(context, databaseName)
        try {
            PdfPageSource(context, input).use { pageSource ->
                assertTrue("fixture must exercise the scanned/image-only path", pageSource.text(0).isBlank())
                val (pageWidth, pageHeight) = pageSource.pageSizesPt().first()
                val bitmap = pageSource.render(0, (pageWidth * 300f / 72f).roundToInt())
                val bitmapWidth = bitmap.width
                val bitmapHeight = bitmap.height
                val boxes = try {
                    PdfOcrEngine(context).use { engine -> engine.recognize(bitmap, "eng") }
                } finally {
                    bitmap.recycle()
                }
                assertTrue("native OCR fixture produced no words", boxes.isNotEmpty())
                val words = boxes.mapIndexed { index, box ->
                    val rect = OcrGeometry.bitmapRectToPdf(
                        box.left,
                        box.top,
                        box.right,
                        box.bottom,
                        bitmapWidth,
                        bitmapHeight,
                        pageWidth,
                        pageHeight,
                    )
                    OcrWord("fixture-page", index, box.text, rect.left, rect.top, rect.right, rect.bottom, box.confidence)
                }
                val asset = Asset(
                    id = UUID.randomUUID().toString(),
                    kind = "pdf",
                    localPath = input.absolutePath,
                    byteSize = input.length(),
                    sha256 = "q14-scanned-fixture",
                    pageCount = pageSource.pageSizesPt().size,
                    name = input.name,
                )
                val notebookId = repository.createPdfNotebook(input.name, asset, pageSource.pageSizesPt(), null)
                val sourcePageId = repository.pages(notebookId).first().first().id
                val persistedWords = words.map { it.copy(pageId = sourcePageId) }
                repository.replaceOcrWords(sourcePageId, persistedWords, "eng")

                val query = "hello world"
                assertTrue(repository.search(query).any { it.pageId == sourcePageId && it.source == "ocr" })
                val extractedNotebookId = repository.extractPageRange(notebookId, 1, 1, "Q14 scanned extract")
                val extractedPageId = repository.pages(extractedNotebookId).first().single().id
                assertTrue("source and extracted pages must have distinct ids", sourcePageId != extractedPageId)
                assertEquals(
                    persistedWords.map { it.copy(pageId = extractedPageId) },
                    repository.ocrWords(extractedPageId),
                )
                assertTrue(repository.search(query).any { it.pageId == extractedPageId && it.source == "ocr" })
            }
        } finally {
            repository.helper.close()
            context.deleteDatabase(databaseName)
            input.delete()
        }
    }
}
