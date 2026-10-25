package com.hashim.notepad.recognition

import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PageKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewQ20BulkIndexCoordinatorTest {
    @Test
    fun totalRunReportsIndexedSkippedAndFailedSeparately() = runBlocking {
        val saved = mutableListOf<String>()
        val pages = listOf(page("indexed"), page("skipped"), page("failed"))
        val summary = coordinator(
            pagesWithBytes = setOf("indexed", "failed"),
            saved = saved,
            candidates = mapOf("indexed" to candidate("indexed")),
        ).index(pages, preferredLanguage = "ar", fallbackLanguages = listOf("en"))

        assertEquals(BulkIndexSummary(total = 3, indexed = 1, skipped = 1, failed = 1), summary)
        assertEquals(listOf("indexed"), saved)
        assertEquals("Handwriting indexing: 1 indexed, 1 skipped, 1 failed", summary.message())
    }

    @Test
    fun preferredModelFailureStillUsesExplicitFallbackAndCountsThePageIndexed() = runBlocking {
        val saved = mutableListOf<String>()
        val attemptedLanguages = mutableListOf<String>()
        val summary = BulkIndexCoordinator(
            loadStrokes = { byteArrayOf(1) },
            ensureModel = { language ->
                attemptedLanguages += language
                language == "en"
            },
            recognizeCandidates = { _, _, language -> listOf(candidate(language)) },
            saveRecognition = { pageId, _ -> saved += pageId },
        ).index(listOf(page("page")), preferredLanguage = "ar", fallbackLanguages = listOf("en"))

        assertEquals(BulkIndexSummary(total = 1, indexed = 1, skipped = 0, failed = 0), summary)
        assertEquals(listOf("ar", "en"), attemptedLanguages)
        assertEquals(listOf("page"), saved)
        assertEquals("Handwriting indexed for search: 1 indexed, 0 skipped, 0 failed", summary.message())
    }

    @Test
    fun allModelFailuresAreFailedAndNeverReportUnconditionalSuccess() = runBlocking {
        val summary = coordinator(
            pagesWithBytes = setOf("page"),
            candidates = emptyMap(),
        ).index(listOf(page("page")), preferredLanguage = "ar", fallbackLanguages = listOf("en"))

        assertEquals(BulkIndexSummary(total = 1, indexed = 0, skipped = 0, failed = 1), summary)
        assertEquals("Handwriting indexing failed: 0 indexed, 0 skipped, 1 failed", summary.message())
        assertTrue(!summary.message().contains("indexed for search"))
    }

    @Test
    fun cancellationFromAProductionCallbackIsRethrown() {
        var cancelled: CancellationException? = null
        try {
            runBlocking {
                BulkIndexCoordinator(
                    loadStrokes = { byteArrayOf(1) },
                    ensureModel = { throw CancellationException("test cancellation") },
                    recognizeCandidates = { _, _, _ -> emptyList() },
                    saveRecognition = { _, _ -> error("must not save") },
                ).index(listOf(page("page")), preferredLanguage = "ar", fallbackLanguages = listOf("en"))
            }
        } catch (error: CancellationException) {
            cancelled = error
        }
        assertEquals("test cancellation", cancelled?.message)
    }

    @Test
    fun failedNewRevisionDoesNotOverwritePriorGoodIndex() = runBlocking {
        val page = page("page", updatedAt = 2L)
        val priorGoodIndex = mutableMapOf(page.id to "old revision text")
        val summary = BulkIndexCoordinator(
            loadStrokes = { byteArrayOf(2) },
            ensureModel = { true },
            recognizeCandidates = { _, _, _ -> emptyList() },
            saveRecognition = { pageId, candidate -> priorGoodIndex[pageId] = candidate.text },
        ).index(listOf(page), preferredLanguage = "ar", fallbackLanguages = listOf("en"))

        assertEquals(BulkIndexSummary(total = 1, indexed = 0, skipped = 0, failed = 1), summary)
        assertEquals("old revision text", priorGoodIndex[page.id])
    }

    private fun coordinator(
        pagesWithBytes: Set<String>,
        saved: MutableList<String> = mutableListOf(),
        candidates: Map<String, InkRecognitionCandidate>,
    ) = BulkIndexCoordinator(
        loadStrokes = { pageId -> byteArrayOf(1).takeIf { pageId in pagesWithBytes } },
        ensureModel = { true },
        recognizeCandidates = { page, _, _ -> candidates[page.id]?.let(::listOf).orEmpty() },
        saveRecognition = { pageId, _ -> saved += pageId },
    )

    private fun page(id: String, updatedAt: Long = 1L) = Page(
        id = id,
        notebookId = "notebook",
        sortKey = 1.0,
        kind = PageKind.BLANK,
        assetId = null,
        pdfPageIndex = null,
        widthPt = 595f,
        heightPt = 842f,
        createdAt = 1L,
        updatedAt = updatedAt,
    )

    private fun candidate(text: String) = InkRecognitionCandidate(text, null, "en")
}
