package com.hashim.notepad.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.ink.brush.InputToolType
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.data.Asset
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.data.PdfMark
import com.hashim.notepad.data.PdfMarkKind
import com.hashim.notepad.ink.BrushSpec
import com.hashim.notepad.ink.InkTextures
import com.hashim.notepad.ink.PageTemplateRenderer
import com.hashim.notepad.ink.PaperTexture
import com.hashim.notepad.ink.StrokeStore
import com.hashim.notepad.ink.drawStrokes
import com.hashim.notepad.pdf.PdfPageSource
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Uses NotePadRepository -> PdfExporter -> PdfBoxExporter -> Pdfium, not a copied polyline model.
 * The reference canvas is the same native template/stroke seam used by InkSurfaceView/PagePreview.
 */
@RunWith(AndroidJUnit4::class)
class ReviewQ19NativePdfFidelityInstrumentedTest {
    @Test
    fun productionExportMatchesNativeRendererForEveryTemplateColorAndBrushFamily() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "review-q19-fidelity-${UUID.randomUUID()}.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        val outputs = mutableListOf<File>()
        val imageFile = File(context.cacheDir, "review-q19-image.png")
        try {
            val fixtures = listOf("#FFFFFFFF", "#FF202124")
            fixtures.forEachIndexed { colorIndex, paperColor ->
                val notebookId = repo.createNotebook("Q19 color $colorIndex", paperColor)
                PageKind.entries.filter { it != PageKind.PDF }.forEachIndexed { pageIndex, kind ->
                    val pageId = repo.addPage(notebookId, kind, widthPt = 300f, heightPt = 240f)
                    val page = repo.pages(notebookId).first().single { it.id == pageId }
                    val strokes = fixtureStrokes(pageIndex)
                    repo.saveStrokes(pageId, StrokeStore.encode(strokes), strokeCount = strokes.size)
                }
                if (colorIndex == 0) {
                    val pageId = repo.addPage(notebookId, PageKind.BLANK, widthPt = 300f, heightPt = 240f)
                    repo.addTextBlock(pageId, 30f, 30f, 200f, "Q19 selectable text", fontSizePt = 14f, colorArgb = Color.BLACK)
                    repo.savePdfMark(
                        PdfMark(
                            id = UUID.randomUUID().toString(),
                            notebookId = notebookId,
                            pageId = pageId,
                            kind = PdfMarkKind.HIGHLIGHT,
                            colorArgb = 0x80FFEB3B.toInt(),
                            quads = listOf(24f, 220f, 180f, 220f, 24f, 204f, 180f, 204f),
                            charStart = 0,
                            charEnd = 4,
                            text = "Q19",
                            note = null,
                            createdAt = 1L,
                            updatedAt = 1L,
                        ),
                    )
                        val pixels = IntArray(48 * 36) { pixel ->
                            val x = pixel % 48
                            val y = pixel / 48
                            if ((x / 6 + y / 6) % 2 == 0) 0xFFE04B4B.toInt() else 0xFF2B5CAA.toInt()
                        }
                        Bitmap.createBitmap(pixels, 48, 36, Bitmap.Config.ARGB_8888).use { bitmap ->
                            imageFile.outputStream().use { output ->
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                            }
                        }
                        val asset = Asset(
                            id = UUID.randomUUID().toString(), kind = "image", localPath = imageFile.absolutePath,
                            byteSize = imageFile.length(), sha256 = "q19-fixture", pageCount = null, name = "q19.png",
                        )
                    repo.addPageImage(pageId, asset, 190f, 130f, 72f, 54f)
                }
                val output = PdfExporter(context, repo).exportNotebook(notebookId, "q19-fidelity-$colorIndex")
                outputs += output
                PDDocument.load(output).use { document ->
                    assertEquals("Every six-template fixture must survive export", if (colorIndex == 0) 7 else 6, document.numberOfPages)
                    if (colorIndex == 0) {
                        assertTrue(PDFTextStripper().getText(document).contains("Q19 selectable text"))
                        assertTrue("A selected mark must remain a printed annotation", document.getPage(6).annotations.isNotEmpty())
                        assertTrue("The selected image must be embedded", document.getPage(6).resources.xObjectNames.iterator().hasNext())
                    }
                }
                val pages = repo.pages(notebookId).first()
                pages.take(6).forEachIndexed { index, page ->
                    val reference = nativeEditorReference(page, paperColor, fixtureStrokes(index))
                    val rendered = PdfPageSource(context, output).use { it.render(index, reference.width) }
                    try {
                        assertSimilar(reference, rendered, "color=$paperColor page=${page.kind}")
                    } finally {
                        reference.recycle()
                        rendered.recycle()
                    }
                }
            }
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            imageFile.delete()
            outputs.forEach { it.delete() }
            File(context.cacheDir, "exports").listFiles()
                ?.filter { it.name.startsWith("q19-fidelity-") }
                ?.forEach { it.delete() }
        }
    }

    @Test
    fun selectedUndecodableInkFailsWithoutPublishingOutput() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "review-q19-corrupt-${UUID.randomUUID()}.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Q19 corrupt ink", "#FFFFFFFF")
            val pageId = repo.addPage(notebookId, PageKind.BLANK, widthPt = 300f, heightPt = 240f)
            repo.saveStrokes(pageId, byteArrayOf(0x00, 0x01, 0x02), strokeCount = 1)
            val result = runCatching { PdfBoxExporter(context, repo).exportNotebook(notebookId, "q19-corrupt-ink") }
            assertTrue("Corrupt selected ink must fail clearly", result.isFailure)
            assertTrue(
                "A failed export must not publish a result",
                context.cacheDir.resolve("exports").listFiles()?.none { it.name.startsWith("q19-corrupt-ink") } != false,
            )
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            File(context.cacheDir, "exports").listFiles()
                ?.filter { it.name.startsWith("q19-corrupt-ink") }
                ?.forEach { it.delete() }
        }
    }

    private fun fixtureStrokes(index: Int): List<Stroke> = buildList {
        add(fixtureStroke(index))
        if (index == 0) add(fixtureStroke(6)) // Tape is an additional layer on the first page.
    }

    private fun fixtureStroke(index: Int): Stroke {
        val specs = listOf(
            BrushSpec(com.hashim.notepad.ink.InkTool.PEN, 0xFF202020.toInt(), 3f, com.hashim.notepad.ink.PenType.FOUNTAIN),
            BrushSpec(com.hashim.notepad.ink.InkTool.PEN, 0xFFB03030.toInt(), 3f, com.hashim.notepad.ink.PenType.BALLPOINT),
            BrushSpec(com.hashim.notepad.ink.InkTool.PEN, 0xFF3050B0.toInt(), 3f, com.hashim.notepad.ink.PenType.PENCIL),
            BrushSpec(com.hashim.notepad.ink.InkTool.PEN, 0xFF308040.toInt(), 3f, com.hashim.notepad.ink.PenType.MARKER),
            BrushSpec(com.hashim.notepad.ink.InkTool.PEN, 0xFF8030A0.toInt(), 3f, com.hashim.notepad.ink.PenType.CALLIGRAPHY),
            BrushSpec(com.hashim.notepad.ink.InkTool.HIGHLIGHTER, 0xFFFFC107.toInt(), 5f),
            BrushSpec(com.hashim.notepad.ink.InkTool.TAPE, 0xFFE09A37.toInt(), 14f),
        )
        val brush = specs[index % specs.size].toBrush()
        val batch = MutableStrokeInputBatch()
        val y = 62f + (index % 3) * 52f
        batch.add(StrokeInput.create(30f, y, 0L, InputToolType.STYLUS, 0.04f, 0.18f, 0f, 0f))
        batch.add(StrokeInput.create(150f, y + 22f, 16L, InputToolType.STYLUS, 0.04f, 0.82f, 0f, 0f))
        batch.add(StrokeInput.create(255f, y - 4f, 32L, InputToolType.STYLUS, 0.04f, 0.5f, 0f, 0f))
        return Stroke(brush, batch.toImmutable())
    }

    private fun nativeEditorReference(page: Page, paperColor: String, strokes: List<Stroke>): Bitmap {
        val bitmap = Bitmap.createBitmap(600, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paperArgb = Color.parseColor(paperColor)
        canvas.scale(2f, 2f)
        canvas.drawColor(paperArgb)
        canvas.drawRect(
            0f,
            0f,
            page.widthPt,
            page.heightPt,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = PaperTexture.shader()
                alpha = 40
                colorFilter = PorterDuffColorFilter(paperArgb, PorterDuff.Mode.MULTIPLY)
            },
        )
        PageTemplateRenderer.draw(
            canvas,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (Color.luminance(paperArgb) < 0.5f) 0xFF3A3A40.toInt() else 0xFFCDD1D8.toInt()
                strokeWidth = 0.8f
            },
            page.widthPt,
            page.heightPt,
            page.kind,
        )
        if (strokes.isNotEmpty()) {
            drawStrokes(
                canvas,
                strokes,
                androidx.ink.rendering.android.canvas.CanvasStrokeRenderer.create(InkTextures.textureStore),
                android.graphics.Matrix(),
                paperArgb,
                canvasHasPageTransform = true,
            )
        }
        return bitmap
    }

    private fun assertSimilar(expected: Bitmap, actual: Bitmap, label: String) {
        assertEquals("Raster dimensions must remain page-aligned: $label", expected.width, actual.width)
        assertEquals("Raster dimensions must remain page-aligned: $label", expected.height, actual.height)
        var differing = 0
        var compared = 0
        for (y in 0 until expected.height step 2) {
            for (x in 0 until expected.width step 2) {
                val a = expected.getPixel(x, y)
                val b = actual.getPixel(x, y)
                compared++
                if (abs(Color.red(a) - Color.red(b)) > 36 ||
                    abs(Color.green(a) - Color.green(b)) > 36 ||
                    abs(Color.blue(a) - Color.blue(b)) > 36
                ) differing++
            }
        }
        assertTrue("Native/export raster mismatch $differing/$compared: $label", differing < compared * 0.08f)
    }
}

private inline fun <T> Bitmap.use(block: (Bitmap) -> T): T = try {
    block(this)
} finally {
    if (!isRecycled) recycle()
}
