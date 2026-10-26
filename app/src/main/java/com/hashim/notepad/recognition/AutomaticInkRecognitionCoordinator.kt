package com.hashim.notepad.recognition

import androidx.ink.strokes.Stroke
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicLong

/**
 * The recognition input is deliberately separate from editor save dirtiness. A successful save is
 * allowed to clear its dirty snapshot without cancelling this request.
 */
data class AutomaticInkRecognitionRequest(
    val pageId: String,
    val revision: Long,
    val strokes: List<Stroke>,
    val pageWidth: Float,
    val pageHeight: Float,
    val preferredLanguage: String,
    val persistenceRevision: Long = revision,
)

/** The small seam used by the production editor and deterministic tests. */
interface InkRecognitionGateway {
    suspend fun ensureModel(language: String): Boolean
    suspend fun isModelDownloaded(language: String): Boolean
    suspend fun recognizeCandidates(
        strokes: List<Stroke>,
        language: String,
        pageWidth: Float,
        pageHeight: Float,
        preContext: String = "",
    ): List<InkRecognitionCandidate>
}

/**
 * Delayed automatic indexing for one editor. [isCurrent] is evaluated both before inference and
 * immediately before persistence, because ML Kit (or a test double) may ignore cancellation.
 */
class AutomaticInkRecognitionCoordinator(
    private val recognitionDelayMillis: Long = 3_100L,
    private val wait: suspend (Long) -> Unit = { delay(it) },
    private val onRequest: (pageId: String, revision: Long) -> Unit = { _, _ -> },
    private val onInvalidation: (pageId: String, expectedRevision: Long, replacementRevision: Long) -> Unit = { page, _, replacement ->
        onRequest(page, replacement)
    },
) {
    companion object {
        // Editors can restart their local edit counter, or edit one page in two panes. Claims
        // must be distinct across every live coordinator; old jobs die with the app process.
        private val persistenceClaims = AtomicLong(System.nanoTime())
    }
    private val lock = Any()
    private var latestRequest: AutomaticInkRecognitionRequest? = null
    private val published = mutableSetOf<Pair<String, Long>>()

    /** Copies the list container before it can be cleared by save/undo UI state. */
    fun submit(
        pageId: String,
        revision: Long,
        strokes: List<Stroke>,
        pageWidth: Float,
        pageHeight: Float,
        preferredLanguage: String,
    ): AutomaticInkRecognitionRequest {
        val request = AutomaticInkRecognitionRequest(
            pageId = pageId,
            revision = revision,
            strokes = strokes.toList(),
            pageWidth = pageWidth,
            pageHeight = pageHeight,
            preferredLanguage = preferredLanguage,
            persistenceRevision = persistenceClaims.incrementAndGet(),
        )
        synchronized(lock) {
            latestRequest = request
            // A newer request makes every older request stale; only deduplicate the current key.
            published.clear()
            // Keep persistence ordering aligned with request ordering, including invalidation.
            onRequest(request.pageId, request.persistenceRevision)
        }
        return request
    }

    /** Invalidates a request when history restore or another non-edit reload replaces the model. */
    fun invalidate(pageId: String? = null) = synchronized(lock) {
        val request = latestRequest
        if (pageId != null && request?.pageId != pageId) return@synchronized
        latestRequest = null
        published.clear()
        // Revocation is persisted before returning, so a save already beyond claimForPersistence
        // cannot publish afterwards. The repository callback only revokes this owner's token.
        request?.let { onInvalidation(it.pageId, it.persistenceRevision, persistenceClaims.incrementAndGet()) }
    }

    suspend fun run(
        request: AutomaticInkRecognitionRequest,
        recognizer: InkRecognitionGateway,
        isCurrent: () -> Boolean,
        save: suspend (request: AutomaticInkRecognitionRequest, language: String, text: String) -> Unit,
    ) {
        wait(recognitionDelayMillis)
        if (!isCurrentRequest(request, isCurrent)) return
        if (isPublished(request)) return

        val languages = RecognitionCandidatePolicy.languageOrder(
            request.preferredLanguage,
            RecognitionCandidatePolicy.fallbackLanguagesFor(request.preferredLanguage),
        )
        val batches = languages.mapNotNull { language ->
            if (!isCurrentRequest(request, isCurrent)) return
            val downloaded = try {
                recognizer.isModelDownloaded(language)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (!isCurrentRequest(request, isCurrent)) return
            if (!downloaded) {
                null
            } else {
                try {
                    RecognitionLanguageResult(
                        language,
                        recognizer.recognizeCandidates(
                            request.strokes,
                            language,
                            request.pageWidth,
                            request.pageHeight,
                            preContext = "",
                        ),
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
        }
        if (!isCurrentRequest(request, isCurrent)) return

        val candidate = RecognitionCandidatePolicy.selectPrimary(
            batches,
            preferredLanguage = languages.first(),
            fallbackLanguages = languages.drop(1),
        ) ?: return
        if (!isCurrentRequest(request, isCurrent)) return
        if (!claimForPersistence(request)) return
        try {
            // The repository-side CAS is the final gate. It remains authoritative if submit()
            // races this point while an older gateway/save path ignores cancellation.
            save(request, candidate.language, candidate.text)
        } catch (failure: Throwable) {
            synchronized(lock) { published.remove(request.pageId to request.persistenceRevision) }
            throw failure
        }
    }

    private fun isCurrentRequest(
        request: AutomaticInkRecognitionRequest,
        isCurrent: () -> Boolean,
    ): Boolean = synchronized(lock) { latestRequest === request } && isCurrent()

    private fun claimForPersistence(request: AutomaticInkRecognitionRequest): Boolean = synchronized(lock) {
        if (latestRequest !== request) return false
        if (!published.add(request.pageId to request.persistenceRevision)) return false
        true
    }

    private fun isPublished(request: AutomaticInkRecognitionRequest): Boolean = synchronized(lock) {
        request.pageId to request.persistenceRevision in published
    }
}
