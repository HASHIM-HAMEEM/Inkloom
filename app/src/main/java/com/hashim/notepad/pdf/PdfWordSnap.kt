package com.hashim.notepad.pdf

import java.text.BreakIterator
import java.util.Locale

data class TextSelectionRange(val start: Int, val end: Int)

enum class PdfSelectionHandle { START, END }

object PdfWordSnap {
    fun wordRangeForPoints(
        layer: PdfGeometryTextLayer,
        points: List<PdfUserPoint>,
        locale: Locale,
        toleranceX: Float,
        toleranceY: Float,
    ): TextSelectionRange? {
        val ranges = points.mapNotNull { point ->
            nearestCharacterIndex(layer, point.x, point.y, toleranceX, toleranceY)
                ?.let { wordRange(layer.text, it, locale) }
        }
        return ranges.takeIf { it.isNotEmpty() }?.let { hits ->
            TextSelectionRange(hits.minOf(TextSelectionRange::start), hits.maxOf(TextSelectionRange::end))
        }
    }

    fun nearestCharacterIndex(
        layer: PdfGeometryTextLayer,
        x: Float,
        y: Float,
        toleranceX: Float,
        toleranceY: Float,
    ): Int? = layer.nearestCharacterOffset(x, y, toleranceX, toleranceY)

    fun nearestCharacterIndex(
        boxes: List<PdfTextRect>,
        x: Float,
        y: Float,
        toleranceX: Float,
        toleranceY: Float,
    ): Int? = boxes.indices
        .asSequence()
        .filter { index ->
            val box = boxes[index]
            box.right >= box.left && box.bottom >= box.top &&
                x >= box.left - toleranceX && x <= box.right + toleranceX &&
                y >= box.top - toleranceY && y <= box.bottom + toleranceY
        }
        .minByOrNull { index ->
            val box = boxes[index]
            val dx = box.centerX() - x
            val dy = box.centerY() - y
            dx * dx + dy * dy
        }

    fun nearestBoundaryOffset(
        layer: PdfGeometryTextLayer,
        x: Float,
        y: Float,
        toleranceY: Float,
    ): Int? = layer.nearestBoundaryOffset(x, y, toleranceY)

    fun rangeForHandle(
        current: TextSelectionRange,
        targetOffset: Int,
        handle: PdfSelectionHandle,
    ): TextSelectionRange? = rangeForHandle(
        anchorOffset = when (handle) {
            PdfSelectionHandle.START -> current.end
            PdfSelectionHandle.END -> current.start
        },
        targetOffset = targetOffset,
        handle = handle,
    )

    fun rangeForHandle(
        anchorOffset: Int,
        targetOffset: Int,
        handle: PdfSelectionHandle,
    ): TextSelectionRange? {
        val target = targetOffset.coerceAtLeast(0)
        val anchor = anchorOffset.coerceAtLeast(0)
        val range = when (handle) {
            PdfSelectionHandle.START -> TextSelectionRange(minOf(target, anchor), maxOf(target, anchor))
            PdfSelectionHandle.END -> TextSelectionRange(minOf(anchor, target), maxOf(anchor, target))
        }
        return range.takeIf { it.start < it.end }
    }

    /** OCR boxes describe words only; this deliberately returns the whole snapped word. */
    fun ocrWordBoundary(
        layer: PdfGeometryTextLayer,
        x: Float,
        y: Float,
        toleranceX: Float,
        toleranceY: Float,
        handle: PdfSelectionHandle,
        anchorOffset: Int,
        locale: Locale,
    ): TextSelectionRange? {
        val character = nearestCharacterIndex(layer, x, y, toleranceX, toleranceY) ?: return null
        val word = wordRange(layer.text, character, locale) ?: return null
        return rangeForHandle(anchorOffset, if (handle == PdfSelectionHandle.START) word.start else word.end, handle)
    }

    fun wordRange(text: String, characterIndex: Int, locale: Locale = Locale.ROOT): TextSelectionRange? {
        if (text.isEmpty() || characterIndex !in text.indices) return null
        val iterator = BreakIterator.getWordInstance(locale)
        iterator.setText(text)
        var start = iterator.preceding(characterIndex + 1)
        if (start == BreakIterator.DONE) start = 0
        var end = iterator.following(characterIndex)
        if (end == BreakIterator.DONE) end = text.length
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        return if (start < end) TextSelectionRange(start, end) else null
    }

    fun quadPoints(rects: List<PdfTextRect>, pageHeight: Float): List<Float> = rects.flatMap { rect ->
        listOf(
            rect.left, pageHeight - rect.top,
            rect.right, pageHeight - rect.top,
            rect.left, pageHeight - rect.bottom,
            rect.right, pageHeight - rect.bottom,
        )
    }

    fun topLeftRects(quads: List<Float>, pageHeight: Float): List<PdfTextRect> =
        PdfMarkGeometry.quads(quads).map { quad ->
            PdfTextRect(quad.left, pageHeight - quad.bottom, quad.right, pageHeight - quad.top)
        }

    private fun PdfTextRect.centerX() = (left + right) * 0.5f
    private fun PdfTextRect.centerY() = (top + bottom) * 0.5f
}
