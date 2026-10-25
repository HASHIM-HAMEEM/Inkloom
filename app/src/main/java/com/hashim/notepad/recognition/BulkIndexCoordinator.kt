package com.hashim.notepad.recognition

import com.hashim.notepad.data.Page
import kotlinx.coroutines.CancellationException

/**
 * Runs the user-invoked all-pages handwriting index without turning model failures into success.
 *
 * The callbacks are deliberately injectable so the production path can retain the existing
 * repository/ML Kit objects while deterministic tests can control model availability and results.
 * A page is skipped when it has no stored stroke bytes or its ink changes during inference;
 * a page with strokes that cannot be
 * decoded, recognized, or persisted is failed. Recognition writes happen only after a candidate
 * has been selected, which preserves an existing index when a newer attempt fails.
 */
class BulkIndexCoordinator(
    private val loadStrokes: suspend (String) -> ByteArray?,
    private val ensureModel: suspend (String) -> Boolean,
    private val recognizeCandidates: suspend (Page, ByteArray, String) -> List<InkRecognitionCandidate>,
    private val saveRecognition: suspend (String, InkRecognitionCandidate) -> Unit,
    private val saveCurrentRecognition: (suspend (String, ByteArray, InkRecognitionCandidate) -> Boolean)? = null,
) {
    suspend fun index(
        pages: List<Page>,
        preferredLanguage: String,
        fallbackLanguages: List<String>,
    ): BulkIndexSummary {
        val languages = RecognitionCandidatePolicy.languageOrder(preferredLanguage, fallbackLanguages)
        var indexed = 0
        var skipped = 0
        var failed = 0

        for (page in pages) {
            try {
                val bytes = loadStrokes(page.id)
                if (bytes == null) {
                    skipped++
                    continue
                }

                val batches = languages.mapNotNull { language ->
                    try {
                        if (!ensureModel(language)) return@mapNotNull null
                        RecognitionLanguageResult(
                            language = language,
                            candidates = recognizeCandidates(page, bytes, language),
                        )
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (_: Throwable) {
                        // A preferred model/recognition failure must not prevent its explicit fallback.
                        null
                    }
                }

                val candidate = RecognitionCandidatePolicy.selectPrimary(
                    batches,
                    preferredLanguage = languages.firstOrNull() ?: preferredLanguage,
                    fallbackLanguages = languages.drop(1),
                )
                if (candidate == null) {
                    failed++
                    continue
                }

                try {
                    val currentBytes = loadStrokes(page.id)
                    if (currentBytes == null || !bytes.contentEquals(currentBytes)) {
                        skipped++
                        continue
                    }
                    val saved = saveCurrentRecognition?.invoke(page.id, bytes, candidate) ?: run {
                        saveRecognition(page.id, candidate)
                        true
                    }
                    if (saved) indexed++ else skipped++
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    failed++
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                failed++
            }
        }

        return BulkIndexSummary(total = pages.size, indexed = indexed, skipped = skipped, failed = failed)
    }
}

data class BulkIndexSummary(
    val total: Int,
    val indexed: Int,
    val skipped: Int,
    val failed: Int,
) {
    init {
        require(total >= 0)
        require(indexed >= 0 && skipped >= 0 && failed >= 0)
        require(indexed + skipped + failed == total)
    }

    /** Text shown by the existing PagesScreen toast; counts remain available to accessibility services. */
    fun message(): String = when {
        total > 0 && indexed == total ->
            "Handwriting indexed for search: $indexed indexed, $skipped skipped, $failed failed"
        total > 0 && indexed == 0 && failed == total ->
            "Handwriting indexing failed: $indexed indexed, $skipped skipped, $failed failed"
        else -> "Handwriting indexing: $indexed indexed, $skipped skipped, $failed failed"
    }
}
