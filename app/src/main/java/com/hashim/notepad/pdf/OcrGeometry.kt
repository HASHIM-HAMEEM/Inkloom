package com.hashim.notepad.pdf

import com.hashim.notepad.data.OcrWord
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class OcrBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val confidence: Float,
    /** The four inverse-mapped corners in original input coordinates, when a transform was applied. */
    val quad: OcrQuad? = null,
)

object OcrGeometry {
    fun isScannedPage(text: String): Boolean = text.count { !it.isWhitespace() } < 20

    fun bitmapRectToPdf(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        bitmapWidth: Int,
        bitmapHeight: Int,
        pageWidthPt: Float,
        pageHeightPt: Float,
    ): PdfTextRect {
        val scaleX = pageWidthPt / bitmapWidth.coerceAtLeast(1)
        val scaleY = pageHeightPt / bitmapHeight.coerceAtLeast(1)
        val pdfLeft = min(left * scaleX, right * scaleX).coerceIn(0f, pageWidthPt)
        val pdfRight = max(left * scaleX, right * scaleX).coerceIn(0f, pageWidthPt)
        val pdfTop = min(top * scaleY, bottom * scaleY).coerceIn(0f, pageHeightPt)
        val pdfBottom = max(top * scaleY, bottom * scaleY).coerceIn(0f, pageHeightPt)
        return PdfTextRect(pdfLeft, pdfTop, pdfRight, pdfBottom)
    }

    /**
     * Convert a word emitted against the processed bitmap back to original input pixels. The inverse is applied to
     * all four corners exactly once; the legacy integer box is the enclosing axis-aligned envelope.
     */
    fun processedBoxToOriginal(
        box: OcrBox,
        processedToOriginal: OcrAffine,
        originalWidth: Int,
        originalHeight: Int,
    ): OcrBox {
        val mapped = processedToOriginal.mapRect(
            box.left.toFloat(),
            box.top.toFloat(),
            box.right.toFloat(),
            box.bottom.toFloat(),
        )
        val clampedRect = mapped.rect.clamp(originalWidth.toFloat(), originalHeight.toFloat())
        return box.copy(
            left = floor(clampedRect.left).toInt().coerceIn(0, originalWidth),
            top = floor(clampedRect.top).toInt().coerceIn(0, originalHeight),
            right = ceil(clampedRect.right).toInt().coerceIn(0, originalWidth),
            bottom = ceil(clampedRect.bottom).toInt().coerceIn(0, originalHeight),
            quad = mapped.quad.clamp(originalWidth.toFloat(), originalHeight.toFloat()),
        )
    }

    private fun OcrFloatRect.clamp(width: Float, height: Float): OcrFloatRect = OcrFloatRect(
        left.coerceIn(0f, width),
        top.coerceIn(0f, height),
        right.coerceIn(0f, width),
        bottom.coerceIn(0f, height),
    )

    private fun OcrQuad.clamp(width: Float, height: Float): OcrQuad = copy(
        topLeft = topLeft.copy(x = topLeft.x.coerceIn(0f, width), y = topLeft.y.coerceIn(0f, height)),
        topRight = topRight.copy(x = topRight.x.coerceIn(0f, width), y = topRight.y.coerceIn(0f, height)),
        bottomRight = bottomRight.copy(x = bottomRight.x.coerceIn(0f, width), y = bottomRight.y.coerceIn(0f, height)),
        bottomLeft = bottomLeft.copy(x = bottomLeft.x.coerceIn(0f, width), y = bottomLeft.y.coerceIn(0f, height)),
    )

    fun toTextLayer(words: List<OcrWord>): PdfGeometryTextLayer {
        val text = StringBuilder()
        val characters = mutableListOf<GeometryTextChar>()
        words.sortedBy(OcrWord::index).forEachIndexed { wordOrder, word ->
            if (word.text.isBlank()) return@forEachIndexed
            if (text.isNotEmpty()) text.append(' ')
            val start = text.length
            text.append(word.text)
            val box = PdfTextRect(word.left, word.top, word.right, word.bottom)
            var offset = start
            while (offset < text.length) {
                val codePoint = text.codePointAt(offset)
                val length = Character.charCount(codePoint)
                characters += GeometryTextChar(
                    text.substring(offset, offset + length),
                    offset,
                    offset + length,
                    box,
                    emptyList(),
                    wordOrder,
                )
                offset += length
            }
        }
        return PdfGeometryTextLayer(text.toString(), characters)
    }
}
