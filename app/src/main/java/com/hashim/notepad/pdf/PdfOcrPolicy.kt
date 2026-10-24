package com.hashim.notepad.pdf

import kotlin.math.abs

internal object PdfOcrPolicy {
    private const val MIN_ARABIC_WORDS_FOR_RETRY = 3
    private const val MIN_SCRIPT_CONFIDENCE_FOR_RETRY = 45f
    private const val MIN_MIXED_ARABIC_CONFIDENCE = 20f
    private const val MIN_MIXED_LATIN_CONFIDENCE = 65f
    private const val MIN_MIXED_LATIN_LETTERS = 2

    /** 300 dpi for every script: on the bench Arabic at 300 dpi + preprocessing scored higher than 200 dpi, and Nastaliq needs the x-height. */
    fun renderDpi(language: String): Int = 300

    /**
     * Automatic passes only touch scanned pages that have no OCR rows yet. An explicit
     * "Recognize" request always runs, even when the PDF carries an embedded text layer:
     * Arabic PDFs frequently embed broken or presentation-form text that is useless for search.
     */
    fun shouldSkipPage(isScannedPage: Boolean, hasOcrWords: Boolean, forceRecognition: Boolean): Boolean =
        !forceRecognition && (!isScannedPage || hasOcrWords)

    fun shouldFailWhenNoWords(requestedPage: Boolean, wordCount: Int): Boolean =
        requestedPage && wordCount == 0

    fun shouldRetryArabicWithSingleBlock(language: String, words: List<OcrBox>): Boolean =
        shouldRetryWithSingleBlock(language, words)

    /** Arabic pages commonly contain English titles, translations, URLs, and footnotes. Keep the models from
     * competing over the same glyphs: run one bounded pass per script and merge only script-valid words. */
    fun shouldUseSeparatedArabicPass(language: String): Boolean =
        language.split('+').any { it == "ara" }

    /** Retry layout only for Arabic-script pages whose automatic layout is sparse or visibly weak. */
    fun shouldRetryWithSingleBlock(language: String, words: List<OcrBox>): Boolean {
        if (!language.split('+').any { it == "ara" || it == "urd" }) return false
        val scriptWords = words.count { containsArabicScript(it.text) }
        val meanConfidence = words.filter { containsArabicScript(it.text) }
            .map { it.confidence }
            .average()
            .takeUnless { it.isNaN() }?.toFloat() ?: 0f
        return scriptWords < MIN_ARABIC_WORDS_FOR_RETRY || meanConfidence < MIN_SCRIPT_CONFIDENCE_FOR_RETRY
    }

    /**
     * Urdu books are usually filed as Arabic-script ("ar") notebooks, and the Arabic model turns Nastaliq into noise
     * with low confidence. When the installed Urdu model is available and the Arabic pass is weak, try urd+eng too.
     */
    fun shouldRetryWithUrdu(language: String, words: List<OcrBox>, urduModelAvailable: Boolean): Boolean {
        if (!urduModelAvailable) return false
        if (!language.split('+').any { it == "ara" }) return false
        val arabic = words.filter { word -> word.text.any { it in '\u0600'..'\u06ff' } }
        if (arabic.isEmpty()) return true
        return arabic.map { it.confidence }.average() < MIN_CONFIDENCE_TO_TRUST_ARABIC
    }

    fun preferUrdu(arabicPass: List<OcrBox>, urduPass: List<OcrBox>): Boolean {
        fun score(words: List<OcrBox>) = words.filter { w -> w.text.any { it in '\u0600'..'\u06ff' } }.sumOf { it.confidence.toDouble() }
        return score(urduPass) > score(arabicPass)
    }

    fun preferSingleBlock(automatic: List<OcrBox>, singleBlock: List<OcrBox>): Boolean =
        arabicWordCount(singleBlock) > arabicWordCount(automatic)

    /** True for the Urdu primary pass; such pages also get a separate English pass merged by [mergeLatinWords]. */
    fun isUrduPass(language: String): Boolean = language.split('+').firstOrNull() == "urd"

    /**
     * Merge an English-only pass into an Urdu-only pass.
     *
     * Running Tesseract as "urd+eng" lets the English model compete inside Nastaliq lines and turns Urdu words into Latin
     * junk. On the NotePad OCR bench, "urd" alone halved the character error on Urdu pages (40% -> 18-24%) and ran faster,
     * but lost English words. This keeps every Urdu word except where a confident, purely Latin English word covers it,
     * which restored English on mixed pages (word accuracy 56% -> 64% on clean mixed Urdu/English).
     */
    fun mergeLatinWords(urdu: List<OcrBox>, english: List<OcrBox>): List<OcrBox> {
        val accepted = english.filter { word ->
            isLatinWord(word.text) && word.text.trim(*LATIN_PUNCTUATION).length >= 2 && word.confidence >= MIN_LATIN_CONFIDENCE
        }
        if (accepted.isEmpty()) return orderForReading(urdu)
        val keptUrdu = urdu.filter { word ->
            val covering = accepted.filter { overlapOfSmaller(word, it) > MIN_OVERLAP }
            covering.isEmpty() || covering.maxOf { it.confidence } <= word.confidence
        }
        val addedLatin = accepted.filter { latin ->
            keptUrdu.none { overlapOfSmaller(latin, it) > MIN_OVERLAP && it.confidence >= latin.confidence }
        }
        return orderForReading(keptUrdu + addedLatin)
    }

    /**
     * Merge independent Arabic and Latin passes for an Arabic notebook. The Arabic pass is the source of truth for
     * Arabic-script words; the English pass supplies Latin words only when they are reasonably confident. A Latin
     * token covering an Arabic box is treated as model competition and is discarded. This is deliberately a small,
     * deterministic policy rather than a text correction layer.
     */
    fun mergeSeparatedArabicAndLatin(arabic: List<OcrBox>, english: List<OcrBox>): List<OcrBox> {
        val keptArabic = arabic.filter { word ->
            containsArabicScript(word.text) && word.confidence >= MIN_MIXED_ARABIC_CONFIDENCE
        }
        val acceptedLatin = english.filter { word ->
            isLatinWord(word.text) && word.text.trim(*LATIN_PUNCTUATION).count { it.isLetter() } >= MIN_MIXED_LATIN_LETTERS &&
                word.confidence >= MIN_MIXED_LATIN_CONFIDENCE
        }
        val addedLatin = acceptedLatin.filter { latin ->
            keptArabic.none { arabicWord -> overlapOfSmaller(latin, arabicWord) >= MIN_OVERLAP }
        }
        return orderForReading(keptArabic + addedLatin)
    }

    /**
     * Tesseract's per-language iterators do not share a stable order. Re-sort merged boxes by visual lines so the
     * database word index, text layer, and each box remain aligned for mixed Urdu/English pages.
     */
    fun orderForReading(words: List<OcrBox>): List<OcrBox> {
        if (words.size < 2) return words
        data class Line(val center: Float, val height: Int, val words: MutableList<OcrBox>)
        val lines = mutableListOf<Line>()
        words.sortedWith(compareBy<OcrBox> { (it.top + it.bottom) / 2f }.thenBy { it.left }).forEach { word ->
            val center = (word.top + word.bottom) / 2f
            val line = lines.lastOrNull { abs(center - it.center) <= 0.5f * maxOf(word.bottom - word.top, it.height) }
            if (line == null) lines += Line(center, (word.bottom - word.top).coerceAtLeast(1), mutableListOf(word))
            else line.words += word
        }
        return lines
            .sortedBy { it.center }
            .flatMap { line ->
                val rtl = line.words.count { containsArabicScript(it.text) } * 2 >= line.words.size
                if (rtl) line.words.sortedByDescending { it.right } else line.words.sortedBy { it.left }
            }
    }

    internal fun isLatinWord(text: String): Boolean =
        text.any { it.code < 128 && it.isLetter() } && text.all { it.code < 128 }

    internal fun containsArabicScript(text: String): Boolean =
        text.any { it.code in 0x0600..0x06ff || it.code in 0x0750..0x077f || it.code in 0x08a0..0x08ff }

    /** Intersection area divided by the smaller box's area (0..1). */
    internal fun overlapOfSmaller(a: OcrBox, b: OcrBox): Float {
        val width = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val height = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (width <= 0 || height <= 0) return 0f
        val smaller = minOf((a.right - a.left).toLong() * (a.bottom - a.top), (b.right - b.left).toLong() * (b.bottom - b.top))
        return (width.toLong() * height).toFloat() / maxOf(1L, smaller)
    }

    private const val MIN_CONFIDENCE_TO_TRUST_ARABIC = 65.0
    private const val MIN_LATIN_CONFIDENCE = 80f
    private const val MIN_OVERLAP = 0.4f
    private val LATIN_PUNCTUATION = charArrayOf('.', ',', ';', ':', '(', ')', '[', ']', '"', '\'')

    private fun arabicWordCount(words: List<OcrBox>): Int =
        words.count { word -> word.text.any { it in '\u0600'..'\u06ff' } }
}
