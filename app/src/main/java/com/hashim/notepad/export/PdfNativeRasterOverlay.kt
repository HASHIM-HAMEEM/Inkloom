package com.hashim.notepad.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.ink.InkTextures
import com.hashim.notepad.ink.PageTemplateRenderer
import com.hashim.notepad.ink.PaperTexture
import com.hashim.notepad.ink.drawStrokes
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Produces a bounded page-sized overlay from the same Android canvas path used by the editor.
 *
 * PDFBox remains responsible for imported source pages, selectable text and image objects. This
 * helper is deliberately limited to paper/template and Ink canvas semantics that cannot be
 * represented faithfully by a single PDF polyline. The pixel cap prevents a large book from
 * turning export into an unbounded raster job.
 */
internal object PdfNativeRasterOverlay {
    const val MAX_PIXELS = 4_000_000
    private const val MAX_SCALE = 2.5f

    fun render(
        page: Page,
        paperArgb: Int,
        strokes: List<Stroke>,
        includePaperAndTemplate: Boolean,
    ): android.graphics.Bitmap {
        require(page.widthPt > 0f && page.heightPt > 0f) { "Cannot rasterize page ${page.id} with invalid size" }
        val scale = min(
            MAX_SCALE,
            sqrt(MAX_PIXELS.toDouble() / (page.widthPt * page.heightPt).toDouble()).toFloat(),
        ).coerceAtLeast(0.01f)
        val width = ceil(page.widthPt * scale).toInt().coerceAtLeast(1)
        val height = ceil(page.heightPt * scale).toInt().coerceAtLeast(1)
        val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        canvas.save()
        canvas.scale(width / page.widthPt, height / page.heightPt)
        if (includePaperAndTemplate) {
            canvas.drawColor(paperArgb)
            val texturePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = PaperTexture.shader()
                alpha = 40
                colorFilter = PorterDuffColorFilter(paperArgb, PorterDuff.Mode.MULTIPLY)
            }
            canvas.drawRect(0f, 0f, page.widthPt, page.heightPt, texturePaint)
            val ruling = if (Color.luminance(paperArgb) < 0.5f) 0xFF3A3A40.toInt() else 0xFFCDD1D8.toInt()
            PageTemplateRenderer.draw(
                canvas,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ruling; strokeWidth = 0.8f },
                page.widthPt,
                page.heightPt,
                page.kind,
            )
        }
        if (strokes.isNotEmpty()) {
            drawStrokes(
                canvas = canvas,
                strokes = strokes,
                renderer = CanvasStrokeRenderer.create(InkTextures.textureStore),
                toCanvas = android.graphics.Matrix(),
                paperArgb = paperArgb,
                canvasHasPageTransform = true,
            )
        }
        canvas.restore()
        return bitmap
    }

    fun drawIntoPdf(
        document: com.tom_roush.pdfbox.pdmodel.PDDocument,
        page: com.tom_roush.pdfbox.pdmodel.PDPage,
        bitmap: android.graphics.Bitmap,
    ) {
        val image = com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(document, bitmap)
        com.tom_roush.pdfbox.pdmodel.PDPageContentStream(
            document,
            page,
            com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode.APPEND,
            true,
            true,
        ).use { stream ->
            stream.saveGraphicsState()
            try {
                // PDF image objects already map their first raster row to the top of the
                // displayed image. An extra canvas-style Y flip inverts the page artwork.
                stream.drawImage(image, 0f, 0f, page.mediaBox.width, page.mediaBox.height)
            } finally {
                stream.restoreGraphicsState()
            }
        }
    }
}
