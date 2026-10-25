package com.hashim.notepad.pdf

import com.hashim.notepad.data.OcrWord
import kotlin.math.abs
import kotlin.math.ln

internal object PdfOcrPolicy {
    private const val MIN_ARABIC_WORDS_FOR_RETRY = 3
    private const val MIN_SCRIPT_CONFIDENCE_FOR_RETRY = 45f
    private const val MIN_MIXED_ARABIC_CONFIDENCE = 20f
    private const val MIN_MIXED_LATIN_CONFIDENCE = 65f
    private const val MIN_MIXED_LAYOUT_CONFIDENCE = 20f
    private const val MIN_MIXED_LATIN_LETTERS = 1
    private const val LINE_EVIDENCE_RATIO = 1.15f
    private const val CONFIDENCE_TIE_BREAK = 15f
    private const val LOW_CONFIDENCE_MEAN = 55f
    private const val MIN_EQUAL_COUNT_SCRIPT_CONFIDENCE_LEAD = 8f
    // A retry must still lead on confidence/completeness, but 0.08 rejects the recorded strong two/three-word
    // candidates (their leads are 0.071 and 0.045 respectively). Keep a bounded, meaningful 0.04 lead.
    private const val MIN_CANDIDATE_REPLACEMENT_MARGIN = 0.04f

    data class CandidateQuality(
        val wordCount: Int,
        val scriptWordCount: Int,
        val characterCount: Int,
        val meanConfidence: Float,
        val score: Float,
    )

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

    /** A page can be searchable while still needing a visible review/retry hint. */
    fun isLowConfidence(words: List<OcrBox>): Boolean =
        words.isNotEmpty() && candidateQuality(words).meanConfidence < LOW_CONFIDENCE_MEAN

    fun lowConfidenceThreshold(): Float = LOW_CONFIDENCE_MEAN

    /**
     * Do not replace an already-recognized page merely because a forced retry returned text. The retry must have a
     * meaningful quality lead in the requested script; this keeps a noisy PSM/model pass from destroying good text.
     */
    fun shouldReplaceExistingOcr(existing: List<OcrWord>, candidate: List<OcrBox>, language: String): Boolean {
        if (candidate.isEmpty()) return false
        if (existing.isEmpty()) return true
        val candidateScore = candidateQuality(candidate, language).score
        val existingScore = existingCandidateQuality(existing, language).score
        if (candidateScore < existingScore + MIN_CANDIDATE_REPLACEMENT_MARGIN) return false
        return hasConservativeSpatialCoverage(candidate, existing.map { word ->
            OcrBox(word.text, word.left.toInt(), word.top.toInt(), word.right.toInt(), word.bottom.toInt(), word.confidence)
        })
    }

    /** Embedded text is retained when it is substantial; OCR is not a blind replacement for a usable text layer. */
    fun shouldPersistOverEmbeddedText(embeddedText: String, candidate: List<OcrBox>): Boolean =
        candidate.isNotEmpty() && !hasSubstantialEmbeddedText(embeddedText)

    private fun hasSubstantialEmbeddedText(embeddedText: String): Boolean =
        !OcrGeometry.isScannedPage(embeddedText) && embeddedText.count { !it.isWhitespace() } >= 20

    fun candidateQuality(words: List<OcrBox>, language: String? = null): CandidateQuality =
        candidateQualityInternal(
            wordCount = words.size,
            scriptWordCount = words.count { isExpectedScript(it.text, language) },
            characterCount = words.sumOf { it.text.codePointCount(0, it.text.length) },
            meanConfidence = words.map { it.confidence.coerceIn(0f, 100f) }.average().takeUnless { it.isNaN() }?.toFloat() ?: 0f,
        )

    /** Mean confidence for the requested script, with zero meaning no script-valid words were recognized. */
    fun scriptMeanConfidence(words: List<OcrBox>, language: String): Float {
        val expected = words.filter { isExpectedScript(it.text, language) }
        return expected.map { it.confidence.coerceIn(0f, 100f) }
            .average().takeUnless { it.isNaN() }?.toFloat() ?: 0f
    }

    private fun existingCandidateQuality(words: List<OcrWord>, language: String? = null): CandidateQuality =
        candidateQualityInternal(
            wordCount = words.size,
            scriptWordCount = words.count { isExpectedScript(it.text, language) },
            characterCount = words.sumOf { it.text.codePointCount(0, it.text.length) },
            meanConfidence = words.map { it.confidence.coerceIn(0f, 100f) }.average().takeUnless { it.isNaN() }?.toFloat() ?: 0f,
        )

    private fun candidateQualityInternal(
        wordCount: Int,
        scriptWordCount: Int,
        characterCount: Int,
        meanConfidence: Float,
    ): CandidateQuality {
        val countEvidence = (ln((wordCount + 1).toDouble()) / ln(9.0)).toFloat().coerceIn(0f, 1f)
        val scriptEvidence = if (wordCount == 0) 0f else scriptWordCount.toFloat() / wordCount
        val textEvidence = (characterCount / 80f).coerceIn(0f, 1f)
        // Confidence leads, while word/script/text evidence prevents a short high-confidence hallucination from
        // replacing a longer, coherent page. This is a selection score, not an accuracy claim.
        val score = (meanConfidence / 100f) * 0.55f + countEvidence * 0.2f + scriptEvidence * 0.15f + textEvidence * 0.1f
        return CandidateQuality(wordCount, scriptWordCount, characterCount, meanConfidence, score)
    }

    private fun isExpectedScript(text: String, language: String?): Boolean {
        val code = language?.lowercase()?.substringBefore('+').orEmpty()
        return when (code) {
            "ara", "urd", "fas", "ar", "ur", "fa" -> containsArabicScript(text)
            "eng", "en" -> isLatinWord(text)
            else -> true
        }
    }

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
        val arabicMean = scriptMeanConfidence(words, "ara")
        val wholePageMean = candidateQuality(words).meanConfidence
        // The Arabic subset can look acceptable while Latin junk drags the whole mixed pass below the existing
        // low-confidence policy. Retry that bounded local case, but do not retry a strong Arabic page unnecessarily.
        return arabicMean < MIN_CONFIDENCE_TO_TRUST_ARABIC || wholePageMean < LOW_CONFIDENCE_MEAN
    }

    fun preferUrdu(arabicPass: List<OcrBox>, urduPass: List<OcrBox>): Boolean {
        val urduScore = candidateQuality(urduPass, "urd").score
        val arabicScore = candidateQuality(arabicPass, "ara").score
        return urduScore > arabicScore && hasConservativeSpatialCoverage(urduPass, arabicPass)
    }

    /**
     * Prefer the bounded PSM_SINGLE_BLOCK retry without treating raw word count as an accuracy oracle.
     *
     * A larger Arabic-script count remains sufficient only when the retry covers every automatic visual line. When
     * counts are equal, the retry must retain that same line/extent coverage and provide a material Arabic-script
     * confidence lead. The selected boxes are returned by the engine unchanged: this policy never normalizes text,
     * invents tokens, or remaps source coordinates.
     */
    fun preferSingleBlock(automatic: List<OcrBox>, singleBlock: List<OcrBox>): Boolean {
        val automaticScriptWords = arabicWordCount(automatic)
        val singleBlockScriptWords = arabicWordCount(singleBlock)
        if (singleBlockScriptWords < automaticScriptWords) return false
        if (!hasConservativeRetryCoverage(singleBlock, automatic)) return false
        if (singleBlockScriptWords > automaticScriptWords) return true

        val automaticScriptConfidence = scriptMeanConfidence(automatic, "ara")
        val singleBlockScriptConfidence = scriptMeanConfidence(singleBlock, "ara")
        return singleBlockScriptConfidence >= automaticScriptConfidence + MIN_EQUAL_COUNT_SCRIPT_CONFIDENCE_LEAD
    }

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
            isMixedLatinOrLayoutToken(word.text) && word.confidence >= MIN_LATIN_CONFIDENCE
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
     * Merge independent Arabic and Latin passes for an Arabic notebook.
     *
     * The two models frequently return boxes for the same glyphs. A single Arabic confidence cutoff is not enough:
     * the Arabic model can confidently turn an English translation into Arabic-looking text, while the English model
     * can confidently return `Gall` over a real Arabic verse. Candidates are therefore compared only when their boxes
     * overlap, using script-valid confidence evidence from the complete visual line. This is intentionally a bounded
     * recognition policy, not a spelling or text correction layer.
     */
    fun mergeSeparatedArabicAndLatin(arabic: List<OcrBox>, english: List<OcrBox>): List<OcrBox> {
        val arabicCandidates = arabic.filter { word ->
            containsArabicScript(word.text) && word.confidence >= MIN_MIXED_ARABIC_CONFIDENCE
        }
        val latinCandidates = english.filter { word ->
            isMixedLatinOrLayoutToken(word.text) && word.confidence >= mixedTokenMinimumConfidence(word.text)
        }
        val keptArabic = arabicCandidates.filter { arabicWord ->
            latinCandidates.none { latinWord ->
                competingRegion(latinWord, arabicWord) &&
                    winnerForOverlap(arabicWord, latinWord, arabicCandidates, latinCandidates) == Script.LATIN
            }
        }
        val addedLatin = latinCandidates.filter { latinWord ->
            arabicCandidates.none { arabicWord ->
                competingRegion(latinWord, arabicWord) &&
                    winnerForOverlap(arabicWord, latinWord, arabicCandidates, latinCandidates) == Script.ARABIC
            }
        }
        return orderForReading(keptArabic + addedLatin)
    }

    /** Include near-overlap on one visual line, where different script models can return slightly different heights. */
    private fun competingRegion(first: OcrBox, second: OcrBox): Boolean =
        overlapOfSmaller(first, second) >= MIN_OVERLAP ||
            (sameVisualLine(first, second) && overlapOfSmaller(first, second) >= MIN_REGION_OVERLAP)

    /** True for English words and compact digits/punctuation emitted by the English pass. */
    internal fun isMixedLatinOrLayoutToken(text: String): Boolean {
        val value = text.trim()
        if (value.isEmpty() || value.any(::isArabicScriptCharacter)) return false
        if (value.any { it.isLetter() && !isLatinLetter(it) }) return false
        if (value.any { !isLatinLayoutCharacter(it) }) return false
        val letters = value.count(::isLatinLetter)
        val digits = value.any(::isUnicodeDecimalDigit)
        val punctuation = value.all { !it.isLetterOrDigit() && !isCombiningMark(it) }
        return letters >= MIN_MIXED_LATIN_LETTERS || digits || punctuation
    }

    private fun mixedTokenMinimumConfidence(text: String): Float =
        if (text.any(::isLatinLetter)) MIN_MIXED_LATIN_CONFIDENCE else MIN_MIXED_LAYOUT_CONFIDENCE

    private fun isLatinLayoutCharacter(character: Char): Boolean =
        isUnicodeDecimalDigit(character) || character in LATIN_PUNCTUATION ||
            isLatinLetter(character) || isCombiningMark(character) ||
            character in MIXED_LAYOUT_PUNCTUATION ||
            character == '\u2018' || character == '\u2019' || character == '\u2013' || character == '\u2014'

    private fun isLatinLetter(character: Char): Boolean =
        character.isLetter() && Character.UnicodeScript.of(character.code) == Character.UnicodeScript.LATIN

    private fun isCombiningMark(character: Char): Boolean =
        Character.getType(character.code) == Character.NON_SPACING_MARK.toInt() ||
            Character.getType(character.code) == Character.COMBINING_SPACING_MARK.toInt() ||
            Character.getType(character.code) == Character.ENCLOSING_MARK.toInt()

    private fun isUnicodeDecimalDigit(character: Char): Boolean =
        Character.getType(character.code) == Character.DECIMAL_DIGIT_NUMBER.toInt()

    private fun isArabicScriptCharacter(character: Char): Boolean =
        (Character.UnicodeScript.of(character.code) == Character.UnicodeScript.ARABIC &&
            (character.isLetter() || isCombiningMark(character))) ||
            (isCombiningMark(character) && (character.code in 0x0600..0x06FF ||
                character.code in 0x0750..0x077F || character.code in 0x08A0..0x08FF))

    private enum class Script { ARABIC, LATIN }

    /** Resolve one overlapping pair using confidence evidence from its visual line, not just the pair's scores. */
    private fun winnerForOverlap(
        arabic: OcrBox,
        latin: OcrBox,
        arabicCandidates: List<OcrBox>,
        latinCandidates: List<OcrBox>,
    ): Script? {
        val arabicEvidence = lineEvidence(arabic, arabicCandidates, Script.ARABIC)
        val latinEvidence = lineEvidence(latin, latinCandidates, Script.LATIN)
        if (arabicEvidence > latinEvidence * LINE_EVIDENCE_RATIO) return Script.ARABIC
        if (latinEvidence > arabicEvidence * LINE_EVIDENCE_RATIO) return Script.LATIN
        return when {
            arabic.confidence - latin.confidence >= CONFIDENCE_TIE_BREAK -> Script.ARABIC
            latin.confidence - arabic.confidence >= CONFIDENCE_TIE_BREAK -> Script.LATIN
            arabic.confidence > latin.confidence -> Script.ARABIC
            latin.confidence > arabic.confidence -> Script.LATIN
            else -> Script.ARABIC
        }
    }

    /** Squared confidence keeps many weak model fragments from outweighing a few strong script-valid words. */
    private fun lineEvidence(candidate: OcrBox, candidates: List<OcrBox>, script: Script): Float =
        candidates.filter { sameVisualLine(candidate, it) }.sumOf { word ->
            val normalized = (word.confidence / 100f).coerceIn(0f, 1f)
            val layoutWeight = if (script == Script.LATIN && word.text.all { !it.isLetterOrDigit() }) 0.25f else 1f
            (normalized * normalized * layoutWeight).toDouble()
        }.toFloat()

    private fun sameVisualLine(first: OcrBox, second: OcrBox): Boolean {
        val firstCenter = (first.top + first.bottom) / 2f
        val secondCenter = (second.top + second.bottom) / 2f
        val firstHeight = (first.bottom - first.top).coerceAtLeast(1)
        val secondHeight = (second.bottom - second.top).coerceAtLeast(1)
        return abs(firstCenter - secondCenter) <= maxOf(6f, 0.5f * maxOf(firstHeight, secondHeight))
    }

    /**
     * Tesseract's per-language iterators do not share a stable order. Re-sort merged boxes by visual lines so the
     * database word index, text layer, and each box remain aligned for mixed Urdu/English pages.
     */
    fun orderForReading(words: List<OcrBox>): List<OcrBox> {
        return OcrReadingOrder.order(words, ::containsArabicScript)
    }

    /**
     * A predominantly Arabic/Urdu line is read from right to left, but a contiguous Latin phrase embedded in it is
     * still read left to right. Sorting every box right-to-left reverses phrases such as "Chapter Two". Keep geometry
     * and source text untouched; this is only an ordering operation.
     */
    internal fun isLatinWord(text: String): Boolean =
        isMixedLatinOrLayoutToken(text) && text.any(::isLatinLetter)

    internal fun containsArabicScript(text: String): Boolean =
        text.any(::isArabicScriptCharacter)

    /** Intersection area divided by the smaller box's area (0..1). */
    internal fun overlapOfSmaller(a: OcrBox, b: OcrBox): Float {
        val width = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val height = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (width <= 0 || height <= 0) return 0f
        val smaller = minOf((a.right - a.left).toLong() * (a.bottom - a.top), (b.right - b.left).toLong() * (b.bottom - b.top))
        return (width.toLong() * height).toFloat() / maxOf(1L, smaller)
    }

    /**
     * A retry may win on confidence only when it still covers most of the baseline's box extent and line span.
     * This is deliberately conservative: a narrower or single-line fragment must not replace a complete page.
     */
    private fun hasConservativeSpatialCoverage(candidate: List<OcrBox>, baseline: List<OcrBox>): Boolean {
        if (candidate.isEmpty()) return false
        if (baseline.isEmpty()) return true
        val candidateExtent = boxExtent(candidate)
        val baselineExtent = boxExtent(baseline)
        val horizontal = coveredInterval(candidateExtent.left, candidateExtent.right, baselineExtent.left, baselineExtent.right)
        val vertical = coveredInterval(candidateExtent.top, candidateExtent.bottom, baselineExtent.top, baselineExtent.bottom)
        val baselineLines = visualLineCount(baseline)
        val candidateLines = visualLineCount(candidate)
        return horizontal >= MIN_RETRY_AXIS_COVERAGE &&
            vertical >= MIN_RETRY_AXIS_COVERAGE &&
            candidateLines >= (baselineLines - 1).coerceAtLeast(1)
    }

    /** Retry-specific coverage is stricter than replacement coverage: every automatic visual line must survive. */
    private fun hasConservativeRetryCoverage(candidate: List<OcrBox>, baseline: List<OcrBox>): Boolean {
        if (candidate.isEmpty()) return false
        if (baseline.isEmpty()) return true
        val candidateExtent = boxExtent(candidate)
        val baselineExtent = boxExtent(baseline)
        if (coveredInterval(candidateExtent.left, candidateExtent.right, baselineExtent.left, baselineExtent.right) < MIN_RETRY_AXIS_COVERAGE ||
            coveredInterval(candidateExtent.top, candidateExtent.bottom, baselineExtent.top, baselineExtent.bottom) < MIN_RETRY_AXIS_COVERAGE
        ) return false

        val candidateLines = visualLines(candidate)
        return visualLines(baseline).all { baselineLine ->
            candidateLines.any { candidateLine ->
                abs(candidateLine.center - baselineLine.center) <= maxOf(6f, 0.5f * maxOf(candidateLine.height, baselineLine.height)) &&
                    coveredInterval(candidateLine.left, candidateLine.right, baselineLine.left, baselineLine.right) >= MIN_RETRY_AXIS_COVERAGE
            }
        }
    }

    private data class BoxExtent(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private data class VisualLine(val extent: BoxExtent, val center: Float, val height: Float) {
        val left: Int get() = extent.left
        val right: Int get() = extent.right
    }

    private fun boxExtent(words: List<OcrBox>): BoxExtent = BoxExtent(
        left = words.minOf { it.left },
        top = words.minOf { it.top },
        right = words.maxOf { it.right },
        bottom = words.maxOf { it.bottom },
    )

    private fun coveredInterval(candidateStart: Int, candidateEnd: Int, baselineStart: Int, baselineEnd: Int): Float {
        val baselineLength = (baselineEnd - baselineStart).coerceAtLeast(1)
        val intersection = (minOf(candidateEnd, baselineEnd) - maxOf(candidateStart, baselineStart)).coerceAtLeast(0)
        return intersection.toFloat() / baselineLength
    }

    private fun visualLineCount(words: List<OcrBox>): Int {
        val centers = mutableListOf<Float>()
        words.sortedBy { (it.top + it.bottom) / 2f }.forEach { word ->
            val center = (word.top + word.bottom) / 2f
            val height = (word.bottom - word.top).coerceAtLeast(1)
            if (centers.none { abs(center - it) <= maxOf(6f, height * 0.5f) }) centers += center
        }
        return centers.size
    }

    private fun visualLines(words: List<OcrBox>): List<VisualLine> {
        val lines = mutableListOf<MutableList<OcrBox>>()
        words.sortedBy { (it.top + it.bottom) / 2f }.forEach { word ->
            val center = (word.top + word.bottom) / 2f
            val height = (word.bottom - word.top).coerceAtLeast(1)
            val line = lines.firstOrNull { wordsInLine ->
                val lineCenter = wordsInLine.map { (it.top + it.bottom) / 2f }.average().toFloat()
                abs(center - lineCenter) <= maxOf(6f, 0.5f * maxOf(height, wordsInLine.maxOf { (it.bottom - it.top).coerceAtLeast(1) }))
            }
            if (line == null) lines += mutableListOf(word) else line += word
        }
        return lines.map { line ->
            VisualLine(
                extent = boxExtent(line),
                center = line.map { (it.top + it.bottom) / 2f }.average().toFloat(),
                height = (line.maxOf { it.bottom } - line.minOf { it.top }).coerceAtLeast(1).toFloat(),
            )
        }
    }

    private const val MIN_CONFIDENCE_TO_TRUST_ARABIC = 65.0
    private const val MIN_LATIN_CONFIDENCE = 80f
    private const val MIN_OVERLAP = 0.4f
    private const val MIN_REGION_OVERLAP = 0.25f
    private const val MIN_RETRY_AXIS_COVERAGE = 0.65f
    private val LATIN_PUNCTUATION = charArrayOf('.', ',', ';', ':', '(', ')', '[', ']', '"', '\'')
    private val MIXED_LAYOUT_PUNCTUATION = charArrayOf('!', '?', '&', '%', '/', '+', '-', '_', '=', '#', '@')

    private fun arabicWordCount(words: List<OcrBox>): Int =
        words.count { word -> containsArabicScript(word.text) }
}
