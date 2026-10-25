package com.hashim.notepad.recognition

import java.util.Locale

data class InkPoint(val x: Float, val y: Float)
data class InkRecognitionCandidate(val text: String, val score: Float?, val language: String)
data class RecognitionLanguageResult(
    val language: String,
    val candidates: List<InkRecognitionCandidate>,
)

enum class RecognitionScript { LATIN, ARABIC }

object RecognitionCandidatePolicy {
    /** Return the explicit preferred language followed by explicit fallbacks. */
    fun fallbackLanguagesFor(preferredLanguage: String): List<String> =
        if (preferredLanguage.equals("en", ignoreCase = true)) listOf("ar") else listOf("en")

    fun languageOrder(preferredLanguage: String, fallbackLanguages: List<String>): List<String> =
        (listOf(preferredLanguage) + fallbackLanguages)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.ROOT) }

    /**
     * Choose a result batch by language, never by comparing scores from different models.
     * The first non-empty batch in the explicit preferred/fallback order wins.
     */
    fun selectBatch(
        results: List<RecognitionLanguageResult>,
        preferredLanguage: String,
        fallbackLanguages: List<String> = emptyList(),
    ): RecognitionLanguageResult? {
        val orderedLanguages = languageOrder(preferredLanguage, fallbackLanguages)
        return orderedLanguages.asSequence()
            .mapNotNull { language ->
                results.firstOrNull { it.language.equals(language, ignoreCase = true) }
            }
            .firstOrNull { it.candidates.isNotEmpty() }
    }

    /**
     * Select within the already selected model only. ML Kit scores are costs, so lower wins;
     * ties retain ML Kit order. Null-scored candidates remain valid and retain returned order.
     */
    fun selectPrimary(
        results: List<RecognitionLanguageResult>,
        preferredLanguage: String,
        fallbackLanguages: List<String> = emptyList(),
    ): InkRecognitionCandidate? = selectBatch(results, preferredLanguage, fallbackLanguages)
        ?.let { selectWithinModel(it.candidates) }

    private fun selectWithinModel(candidates: List<InkRecognitionCandidate>): InkRecognitionCandidate? {
        if (candidates.isEmpty()) return null
        // ML Kit already orders its candidates. An unscored candidate cannot be treated as worse than a numeric one.
        if (candidates.any { it.score == null || !it.score!!.isFinite() }) return candidates.first()
        var best: InkRecognitionCandidate? = null
        for (candidate in candidates) {
            val current = best
            if (current == null || (candidate.score != null &&
                    (current.score == null || candidate.score < current.score!!))) {
                best = candidate
            }
        }
        return best
    }

    fun scriptOf(text: String): RecognitionScript? {
        for (character in text) {
            when (character.code) {
                in 0x0041..0x005A, in 0x0061..0x007A, in 0x00C0..0x024F, in 0x1E00..0x1EFF ->
                    return RecognitionScript.LATIN
                in 0x0600..0x06FF, in 0x0750..0x077F, in 0x08A0..0x08FF,
                in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> return RecognitionScript.ARABIC
            }
        }
        return null
    }

    fun directionFor(text: String): String = when (scriptOf(text)) {
        RecognitionScript.ARABIC -> "rtl"
        RecognitionScript.LATIN -> "ltr"
        null -> "auto"
    }
}
