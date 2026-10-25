package com.hashim.notepad.export

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.pdf.PdfPageSource
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewQ04FallbackExportInstrumentedTest {
    @Test
    fun ReviewQ04_primaryFailureFallbackPreservesRangeAndIncludeOptions() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "review-q04-fallback.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        var withText: File? = null
        var withoutText: File? = null
        try {
            val notebookId = repo.createNotebook("Q04 fallback", null)
            val firstPage = repo.addPage(notebookId, PageKind.BLANK, widthPt = 300f, heightPt = 300f)
            val secondPage = repo.addPage(notebookId, PageKind.BLANK, widthPt = 400f, heightPt = 300f)
            repo.addPage(notebookId, PageKind.BLANK, widthPt = 500f, heightPt = 300f)
            repo.addTextBlock(firstPage, 24f, 48f, 240f, "selected fallback text", fontSizePt = 28f, colorArgb = Color.BLACK)
            repo.addTextBlock(secondPage, 24f, 48f, 300f, "second selected page", fontSizePt = 28f, colorArgb = Color.BLACK)

            val forcedPrimaryFailure = PdfExportBackend { _, _, _, _ ->
                error("forced PdfBox failure for Q04")
            }
            val exporter = PdfExporter(context, repo, primaryExporter = forcedPrimaryFailure)
            withText = exporter.exportNotebook(
                notebookId = notebookId,
                title = "q04-fallback-range",
                options = PdfExportOptions(
                    pageRange = 0..0,
                    includeInk = false,
                    includeImages = false,
                    includeText = true,
                    includeMarks = true,
                    flattenMarks = false,
                ),
            )
            PDDocument.load(withText!!).use { document ->
                assertEquals("Fallback must publish only the selected page", 1, document.numberOfPages)
                assertEquals(300f, document.getPage(0).mediaBox.width, 0.01f)
            }
            PdfPageSource(context, withText!!).use { source ->
                assertTrue("Included text must remain visible in fallback output", darkPixelCount(source.render(0, 300)) > 0)
            }

            withoutText = exporter.exportNotebook(
                notebookId = notebookId,
                title = "q04-fallback-range",
                options = PdfExportOptions(
                    pageRange = 0..1,
                    includeInk = false,
                    includeImages = false,
                    includeText = false,
                    includeMarks = true,
                    flattenMarks = false,
                ),
            )
            PDDocument.load(withoutText!!).use { document ->
                assertEquals("Fallback must preserve the selected two-page range", 2, document.numberOfPages)
                assertEquals(300f, document.getPage(0).mediaBox.width, 0.01f)
                assertEquals(400f, document.getPage(1).mediaBox.width, 0.01f)
            }
            PdfPageSource(context, withoutText!!).use { source ->
                assertEquals("Excluded text must not be painted by fallback", 0, darkPixelCount(source.render(0, 300)))
            }
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            withText?.delete()
            withoutText?.delete()
            File(context.cacheDir, "exports").listFiles()
                ?.filter { it.name.startsWith("q04-fallback-range-") }
                ?.forEach { it.delete() }
        }
    }

    /** Baseline-compatible: PdfBox fails on the selected page, so fallback must refuse corrupted content. */
    @Test
    fun ReviewQ04_primaryFailureWithMissingPdfAssetFailsWithoutPublishing() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "review-q04-missing-asset.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Q04 missing asset", null)
            repo.addPage(
                notebookId = notebookId,
                kind = PageKind.PDF,
                widthPt = 300f,
                heightPt = 300f,
                assetId = "missing-asset",
                pdfPageIndex = 0,
            )

            val result = runCatching {
                PdfExporter(context, repo).exportNotebook(
                    notebookId = notebookId,
                    title = "q04-missing-asset",
                    options = PdfExportOptions(pageRange = 0..0),
                )
            }
            assertTrue("Fallback must fail clearly when it cannot render selected PDF content", result.isFailure)
            assertTrue(
                "A failed fallback must not publish an output",
                File(context.cacheDir, "exports").listFiles()
                    ?.none { it.name.startsWith("q04-missing-asset-") } != false,
            )
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            File(context.cacheDir, "exports").listFiles()
                ?.filter { it.name.startsWith("q04-missing-asset-") || it.name == "q04-missing-asset.pdf" }
                ?.forEach { it.delete() }
        }
    }

    private fun darkPixelCount(bitmap: Bitmap): Int {
        var count = 0
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.red(pixel) < 100 && Color.green(pixel) < 100 && Color.blue(pixel) < 100) count++
            }
        }
        bitmap.recycle()
        return count
    }
}
