package com.hashim.notepad.pdf

import kotlin.math.abs

/** Geometry-only wide-gutter ordering; ambiguous layouts retain visual-line order. */
internal object OcrReadingOrder {
    private data class ReadingLine(val center: Float, val top: Int, val bottom: Int, val words: MutableList<OcrBox>) {
        val left: Int get() = words.minOf { it.left }
        val right: Int get() = words.maxOf { it.right }
    }
    private data class ColumnSplit(
        val left: List<ReadingLine>, val right: List<ReadingLine>, val spanning: List<ReadingLine>, val gutter: Float,
    )

    fun order(words: List<OcrBox>, isRtl: (String) -> Boolean): List<OcrBox> {
        if (words.size < 2) return words
        val lines = buildLines(words)
        fun visualOrder() = lines.sortedBy { it.center }.flatMap { orderLine(it, isRtl) }
        val split = findRepeatedGutter(lines) ?: return visualOrder()
        val pageRtl = words.count { isRtl(it.text) } * 2 >= words.size
        val columns = if (pageRtl) listOf(split.right, split.left) else listOf(split.left, split.right)
        val first = minOf(split.left.minOf { it.top }, split.right.minOf { it.top })
        val last = maxOf(split.left.maxOf { it.bottom }, split.right.maxOf { it.bottom })
        val before = split.spanning.filter { it.bottom <= first }.sortedBy { it.center }
        val after = split.spanning.filter { it.top >= last }.sortedBy { it.center }
        if (before.size + after.size != split.spanning.size) return visualOrder()
        return before.flatMap { orderLine(it, isRtl) } +
            columns.flatMap { column -> column.sortedBy { it.center }.flatMap { orderLine(it, isRtl) } } +
            after.flatMap { orderLine(it, isRtl) }
    }

    private fun buildLines(words: List<OcrBox>): List<ReadingLine> {
        val lines = mutableListOf<ReadingLine>()
        words.withIndex().sortedWith(compareBy<IndexedValue<OcrBox>> { (it.value.top + it.value.bottom) / 2f }
            .thenBy { it.value.left }.thenBy { it.index }).forEach { indexed ->
            val word = indexed.value
            val center = (word.top + word.bottom) / 2f
            val height = (word.bottom - word.top).coerceAtLeast(1)
            val line = lines.firstOrNull { abs(center - it.center) <= maxOf(6f, 0.5f * maxOf(height, it.bottom - it.top)) }
            if (line == null) lines += ReadingLine(center, word.top, word.bottom, mutableListOf(word))
            else line.words += word
        }
        return lines
    }

    private fun findRepeatedGutter(lines: List<ReadingLine>): ColumnSplit? {
        if (lines.size < 2) return null
        val heights = lines.map { (it.bottom - it.top).coerceAtLeast(1).toFloat() }.sorted()
        val pageWidth = (lines.maxOf { it.right } - lines.minOf { it.left }).coerceAtLeast(1)
        val minimum = maxOf(8f, heights[heights.size / 2] * 2f, pageWidth * 0.2f)
        // Aligned columns already share a y-line. Find gaps BETWEEN WORDS, not between merged whole-line extents.
        val gaps = lines.flatMap { line ->
            line.words.sortedBy { it.left }.zipWithNext().mapNotNull { (left, right) ->
                val width = (right.left - left.right).toFloat()
                if (width >= minimum) (left.right + right.left) / 2f to width else null
            }
        }
        var best: ColumnSplit? = null
        gaps.forEach { (cut, width) ->
            val leftLines = mutableListOf<ReadingLine>()
            val rightLines = mutableListOf<ReadingLine>()
            val spanning = mutableListOf<ReadingLine>()
            lines.forEach { line ->
                val left = line.words.filter { it.right <= cut }
                val right = line.words.filter { it.left >= cut }
                val crosses = line.words.any { it.left < cut && it.right > cut }
                val separation = if (left.isNotEmpty() && right.isNotEmpty()) right.minOf { it.left } - left.maxOf { it.right } else null
                if (crosses || (separation != null && separation < minimum)) {
                    spanning += line
                } else {
                    if (left.isNotEmpty()) leftLines += line.copy(words = left.toMutableList())
                    if (right.isNotEmpty()) rightLines += line.copy(words = right.toMutableList())
                }
            }
            if (leftLines.isNotEmpty() && rightLines.isNotEmpty() && (leftLines.size >= 2 || rightLines.size >= 2) &&
                (best == null || width > best!!.gutter)) {
                best = ColumnSplit(leftLines, rightLines, spanning, width)
            }
        }
        return best
    }

    private fun orderLine(line: ReadingLine, isRtl: (String) -> Boolean): List<OcrBox> {
        val rtl = line.words.count { isRtl(it.text) } * 2 >= line.words.size
        if (!rtl) return line.words.sortedBy { it.left }
        data class Run(val rtl: Boolean, val words: MutableList<OcrBox>)
        val runs = mutableListOf<Run>()
        line.words.sortedBy { it.left }.forEach { word ->
            val wordRtl = isRtl(word.text)
            val previous = runs.lastOrNull()
            if (previous == null || previous.rtl != wordRtl) runs += Run(wordRtl, mutableListOf(word))
            else previous.words += word
        }
        return runs.asReversed().flatMap { run -> if (run.rtl) run.words.sortedByDescending { it.right } else run.words.sortedBy { it.left } }
    }
}
