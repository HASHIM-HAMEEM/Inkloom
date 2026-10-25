package com.hashim.notepad.pdf

import com.hashim.notepad.data.OcrWord
import kotlin.math.abs

/** Text coverage is a conservative trigger, not evidence that an image exists or a learned layout detector. */
internal object OcrMixedPage {
    fun needsRecognition(layer: PdfGeometryTextLayer, pageHeightPt: Float): Boolean {
        if (!isUsable(layer)) return true
        if (!pageHeightPt.isFinite() || pageHeightPt <= 0f) return false
        val bodyBands = BooleanArray(12)
        layer.characters.filter { it.text.any { value -> !value.isWhitespace() } }.forEach { character ->
            val center = (character.box.top + character.box.bottom) / 2f
            val normalized = center / pageHeightPt
            if (normalized in 0.15f..0.9f) {
                val band = ((normalized - 0.15f) / 0.75f * bodyBands.size).toInt().coerceIn(bodyBands.indices)
                bodyBands[band] = true
            }
        }
        // A header/footer or a very short body cannot establish a complete selectable page. OCR may add body text;
        // the embedded layer remains authoritative wherever its geometry overlaps an OCR candidate.
        return bodyBands.count { it } < 3
    }

    fun isUsable(layer: PdfGeometryTextLayer): Boolean {
        if (layer.text.count { !it.isWhitespace() } < 20) return false
        val characters = layer.characters.filter { it.text.any { value -> !value.isWhitespace() } }
        return characters.isNotEmpty() && characters.all { valid(it.box) }
    }

    fun combine(embedded: PdfGeometryTextLayer, words: List<OcrWord>): PdfGeometryTextLayer {
        val embeddedBoxes = embedded.characters.filter { it.text.any { value -> !value.isWhitespace() } }
            .filter { valid(it.box) }.groupBy { it.lineIndex }.values.map { line ->
                PdfTextRect(line.minOf { it.box.left }, line.minOf { it.box.top },
                    line.maxOf { it.box.right }, line.maxOf { it.box.bottom })
            }
        val body = words.sortedBy { it.index }.filter { word ->
            val rect = PdfTextRect(word.left, word.top, word.right, word.bottom)
            word.text.isNotBlank() && valid(rect) && word.confidence.isFinite() && word.confidence >= 20f &&
                embeddedBoxes.none { overlaps(rect, it) }
        }
        if (body.isEmpty()) return embedded

        data class Chunk(val text: String, val characters: List<GeometryTextChar>, val top: Float, val bottom: Float)
        fun chunks(layer: PdfGeometryTextLayer): List<Chunk> = layer.characters.groupBy { it.lineIndex }
            .values.map { characters ->
                val start = characters.minOf { it.start }
                val end = characters.maxOf { it.end }
                Chunk(layer.text.substring(start, end), characters.map { it.copy(start = it.start - start, end = it.end - start) },
                    characters.minOf { it.box.top }, characters.maxOf { it.box.bottom })
            }
        // OCR order is already resolved by the engine's column/directional policy. Do not globally re-sort it by y.
        val output = chunks(OcrGeometry.toTextLayer(body)).toMutableList()
        chunks(embedded).sortedBy { it.top }.forEach { header ->
            val center = (header.top + header.bottom) / 2f
            val position = output.indexOfFirst { (it.top + it.bottom) / 2f >= center }.takeIf { it >= 0 } ?: output.size
            output.add(position, header)
        }
        val text = StringBuilder()
        val characters = mutableListOf<GeometryTextChar>()
        output.forEachIndexed { index, chunk ->
            if (text.isNotEmpty()) {
                val previous = output[index - 1]
                val sameLine = abs((previous.top + previous.bottom) - (chunk.top + chunk.bottom)) <=
                    maxOf(previous.bottom - previous.top, chunk.bottom - chunk.top)
                text.append(if (sameLine) ' ' else '\n')
            }
            val offset = text.length
            text.append(chunk.text)
            characters += chunk.characters.map { it.copy(start = it.start + offset, end = it.end + offset, lineIndex = index) }
        }
        return PdfGeometryTextLayer(text.toString(), characters)
    }

    private fun valid(rect: PdfTextRect): Boolean = rect.left.isFinite() && rect.top.isFinite() &&
        rect.right.isFinite() && rect.bottom.isFinite() && rect.right > rect.left && rect.bottom > rect.top

    private fun overlaps(first: PdfTextRect, second: PdfTextRect): Boolean {
        val width = minOf(first.right, second.right) - maxOf(first.left, second.left)
        val height = minOf(first.bottom, second.bottom) - maxOf(first.top, second.top)
        if (width <= 0f || height <= 0f) return false
        val candidateArea = (first.right - first.left) * (first.bottom - first.top)
        return width * height / candidateArea.coerceAtLeast(0.0001f) >= 0.6f
    }
}
