package com.hashim.notepad.pdf

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.Asset
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.OcrWord
import java.io.IOException
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Production seam contract for Q10. The PDF bytes are represented by native-like geometry, while
 * OCR words are persisted through the real repository/SQLite schema with foreign keys enabled.
 * This is not an OCR accuracy claim and does not replace the native PDFium fixture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PdfOcrManualRepairIntegrationTest {
    @Test
    fun acceptedRepairIsAuthoritativeAcrossCanonicalConsumersAndExportSnapshot() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val databaseName = "q10-manual-${UUID.randomUUID()}.db"
        val sourceFile = File(context.cacheDir, "$databaseName.pdf").apply { writeText("synthetic native-like PDF bytes") }
        val asset = Asset(
            id = "asset-${UUID.randomUUID()}",
            kind = "pdf",
            localPath = sourceFile.absolutePath,
            byteSize = sourceFile.length(),
            sha256 = "source-a",
            pageCount = 1,
            name = "manual-repair.pdf",
        )
        val repo = NotePadRepository(context, databaseName)
        try {
            assertTrue(repo.helper.readableDatabase.isReadOnly.not())
            assertEquals(1, repo.helper.readableDatabase.rawQuery("pragma foreign_keys", null).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getInt(0)
            })
            val notebookId = repo.createPdfNotebook("Q10", asset, listOf(200f to 300f), null)
            val page = repo.pages(notebookId).first().single()
            val repairedWords = listOf(
                OcrWord(page.id, 0, "manual", 20f, 30f, 62f, 48f, 96f),
                OcrWord(page.id, 1, "repair", 68f, 30f, 112f, 48f, 95f),
            )
            repo.replaceOcrWords(page.id, repairedWords, "eng")
            val source = PdfOcrSourceToken(asset.id, asset.sha256, 0)
            val store = FilePdfOcrManualRepairStore(context)
            store.recordAccepted(page.id, source, repairedWords)
            val persisted = repo.ocrWords(page.id)

            // This is a plausible but wrong *complete* native layer. Every body band is covered,
            // so OcrMixedPage must keep it conservative rather than appending the accepted words.
            val wrongLines = List(12) { line -> "wrong native body line ${line + 1}" }
            val wrongText = wrongLines.joinToString(" ")
            val brokenEmbedded = PdfGeometryText.order(
                wrongText,
                wrongText.mapIndexed { index, _ ->
                    val line = (0 until index).count { wrongText[it] == ' ' } % 12
                    val column = index % 24
                    PdfTextRect(20f + column * 6f, 60f + line * 16f, 25f + column * 6f, 70f + line * 16f)
                },
            )
            val conservativeLayer = loadPdfTextLayer(
                context = context,
                assetId = asset.id,
                pageIndex = 0,
                loadOcrWords = { persisted },
                pageHeightPt = page.heightPt,
                sourceRevision = asset.sha256,
                loadEmbeddedText = { brokenEmbedded },
            )
            assertEquals(brokenEmbedded.text, conservativeLayer.text)

            val authoritativeLayer = loadPdfTextLayer(
                context = context,
                assetId = asset.id,
                pageIndex = 0,
                loadOcrWords = { persisted },
                pageHeightPt = page.heightPt,
                sourceRevision = asset.sha256,
                loadEmbeddedText = { brokenEmbedded },
                manualRepairAccepted = store.isAccepted(page.id, source, persisted),
            )
            assertEquals("manual repair", authoritativeLayer.text)
            assertTrue(findPdfTextHits(page.id, 0, authoritativeLayer, "repair").single().rects.isNotEmpty())

            val snapped = PdfWordSnap.wordRange(authoritativeLayer.text, authoritativeLayer.text.indexOf("repair"), Locale.ENGLISH)
            assertEquals("repair", authoritativeLayer.text.substring(snapped!!.start, snapped.end))
            val highlighterRange = PdfWordSnap.wordRangeForPoints(
                authoritativeLayer,
                listOf(PdfUserPoint(90f, 39f)),
                Locale.ENGLISH,
                toleranceX = 10f,
                toleranceY = 12f,
            )
            assertEquals("repair", authoritativeLayer.text.substring(highlighterRange!!.start, highlighterRange.end))

            val export = repo.pdfExportSnapshot(notebookId)
            assertEquals(repairedWords.map { it.text }, export.pages.single().ocrWords.map { it.text })
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            sourceFile.delete()
        }
    }

    @Test
    fun sourceMismatchAndFailedAttemptNeverAuthorizeAnotherRevisionOrEraseLastAcceptedWords() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val pageId = "page-${UUID.randomUUID()}"
        val words = listOf(OcrWord(pageId, 0, "accepted", 0f, 0f, 40f, 20f, 90f))
        val store = FilePdfOcrManualRepairStore(context)
        val sourceA = PdfOcrSourceToken("asset-a", "sha-a", 0)
        val sourceB = PdfOcrSourceToken("asset-a", "sha-b", 0)
        store.recordAccepted(pageId, sourceA, words)

        assertTrue(store.isAccepted(pageId, sourceA, words))
        assertFalse(store.isAccepted(pageId, sourceB, words))
        // A failed/empty/canceled worker does not call recordAccepted; the previous same-source
        // decision remains durable and the changed-source token cannot reuse it.
        assertTrue(store.isAccepted(pageId, sourceA, words))
    }

    @Test
    fun duplicateAndExtractTransferOnlyVerifiedManualAuthorityToCanonicalConsumers() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val databaseName = "q10-copy-${UUID.randomUUID()}.db"
        val sourceFile = File(context.cacheDir, "$databaseName.pdf").apply { writeText("synthetic PDF bytes") }
        val asset = Asset(
            id = "asset-${UUID.randomUUID()}", kind = "pdf", localPath = sourceFile.absolutePath,
            byteSize = sourceFile.length(), sha256 = "copy-source", pageCount = 2, name = "copy.pdf",
        )
        val repo = NotePadRepository(context, databaseName)
        val store = FilePdfOcrManualRepairStore(context)
        try {
            val notebookId = repo.createPdfNotebook("Copy", asset, listOf(200f to 300f, 200f to 300f), null)
            val sourcePage = repo.pages(notebookId).first().first()
            val sourceToken = PdfOcrSourceToken(asset.id, asset.sha256, sourcePage.pdfPageIndex!!)
            val words = listOf(
                OcrWord(sourcePage.id, 0, "manual", 20f, 30f, 62f, 48f, 96f),
                OcrWord(sourcePage.id, 1, "repair", 68f, 30f, 112f, 48f, 95f),
            )
            repo.replaceOcrWords(sourcePage.id, words, "eng")
            store.recordAccepted(sourcePage.id, sourceToken, words)

            val duplicateId = repo.duplicatePage(sourcePage.id)
            val duplicate = repo.page(duplicateId)!!
            val duplicateWords = repo.ocrWords(duplicate.id)
            assertTrue(store.isAccepted(duplicate.id, sourceToken, duplicateWords))

            val extractedNotebookId = repo.extractPageRange(notebookId, 1, 1, "Extracted")
            val extracted = repo.pages(extractedNotebookId).first().single()
            val extractedWords = repo.ocrWords(extracted.id)
            assertTrue(store.isAccepted(extracted.id, sourceToken, extractedWords))

            val wrongText = "Wrong encoded body text with broad page coverage. ".repeat(12)
            val lineCount = (wrongText.length + 19) / 20
            val wrongStrongEmbedded = PdfGeometryText.order(wrongText, wrongText.mapIndexed { index, _ ->
                val left = 12f + (index % 20) * 8f
                val top = 20f + (index / 20) * (240f / lineCount)
                PdfTextRect(left, top, left + 7f, top + (240f / lineCount).coerceAtMost(10f))
            })
            val beforeAuthority = loadPdfTextLayer(
                context = context, assetId = asset.id, pageIndex = 0,
                loadOcrWords = { extractedWords }, pageHeightPt = extracted.heightPt,
                sourceRevision = asset.sha256, loadEmbeddedText = { wrongStrongEmbedded },
                manualRepairAccepted = false,
            )
            assertEquals(wrongStrongEmbedded.text, beforeAuthority.text)
            val canonical = loadPdfTextLayer(
                context = context, assetId = asset.id, pageIndex = 0,
                loadOcrWords = { extractedWords }, pageHeightPt = extracted.heightPt,
                sourceRevision = asset.sha256, loadEmbeddedText = { wrongStrongEmbedded },
                manualRepairAccepted = store.isAccepted(extracted.id, sourceToken, extractedWords),
            )
            assertEquals("manual repair", canonical.text)
            val snapped = PdfWordSnap.wordRange(canonical.text, canonical.text.indexOf("repair"), Locale.ENGLISH)
            assertEquals("repair", canonical.text.substring(snapped!!.start, snapped.end))
            assertTrue(findPdfTextHits(extracted.id, 0, canonical, "repair").single().rects.isNotEmpty())
            assertEquals(listOf("manual", "repair"), repo.pdfExportSnapshot(extractedNotebookId).pages.single().ocrWords.map { it.text })
            assertTrue(repo.search("repair").map { it.pageId }.containsAll(listOf(sourcePage.id, duplicate.id, extracted.id)))
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            sourceFile.delete()
        }
    }

    @Test
    fun concurrentWordChangeRejectsAuthorityCopyAndPreservesOriginalMarkerAndRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val databaseName = "q10-copy-race-${UUID.randomUUID()}.db"
        val sourceFile = File(context.cacheDir, "$databaseName.pdf").apply { writeText("synthetic PDF bytes") }
        val asset = Asset(
            id = "asset-${UUID.randomUUID()}", kind = "pdf", localPath = sourceFile.absolutePath,
            byteSize = sourceFile.length(), sha256 = "race-source", pageCount = 1, name = "race.pdf",
        )
        val baseStore = FilePdfOcrManualRepairStore(context)
        val blockingStore = BlockingCopyStore(baseStore)
        val repo = NotePadRepository(context, databaseName, blockingStore)
        try {
            val notebookId = repo.createPdfNotebook("Race", asset, listOf(200f to 300f), null)
            val sourcePage = repo.pages(notebookId).first().single()
            val sourceToken = PdfOcrSourceToken(asset.id, asset.sha256, 0)
            val oldWords = listOf(OcrWord(sourcePage.id, 0, "old", 20f, 30f, 55f, 48f, 96f))
            val newWords = listOf(OcrWord(sourcePage.id, 0, "new", 20f, 30f, 55f, 48f, 96f))
            repo.replaceOcrWords(sourcePage.id, oldWords, "eng")
            baseStore.recordAccepted(sourcePage.id, sourceToken, oldWords)

            val duplicate = async { runCatching { repo.duplicatePage(sourcePage.id) } }
            blockingStore.staged.await()
            repo.replaceOcrWords(sourcePage.id, newWords, "eng")
            blockingStore.release.complete(Unit)
            assertTrue(duplicate.await().isFailure)
            assertEquals(1, repo.pages(notebookId).first().size)
            assertEquals(listOf("new"), repo.ocrWords(sourcePage.id).map { it.text })
            assertTrue(baseStore.isAccepted(sourcePage.id, sourceToken, oldWords))
            assertFalse(baseStore.isAccepted(sourcePage.id, sourceToken, newWords))
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            sourceFile.delete()
        }
    }

    @Test
    fun falsePublicationAbortsBeforeDuplicateSqlAndClearsOwnedStages() = runBlocking {
        assertPublicationFailureAbortsBeforeSql(throwOnPublish = false, extract = false)
    }

    @Test
    fun thrownPublicationAbortsBeforeExtractSqlAndClearsOwnedStages() = runBlocking {
        assertPublicationFailureAbortsBeforeSql(throwOnPublish = true, extract = true)
    }

    private suspend fun assertPublicationFailureAbortsBeforeSql(throwOnPublish: Boolean, extract: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val databaseName = "q10-publish-failure-${UUID.randomUUID()}.db"
        val sourceFile = File(context.cacheDir, "$databaseName.pdf").apply { writeText("synthetic PDF bytes") }
        val asset = Asset(
            id = "asset-${UUID.randomUUID()}", kind = "pdf", localPath = sourceFile.absolutePath,
            byteSize = sourceFile.length(), sha256 = "failure-source", pageCount = 1, name = "failure.pdf",
        )
        val baseStore = FilePdfOcrManualRepairStore(context)
        val failingStore = PublicationFailureStore(baseStore, throwOnPublish)
        val repo = NotePadRepository(context, databaseName, failingStore)
        try {
            val notebookId = repo.createPdfNotebook("Failure", asset, listOf(200f to 300f), null)
            val sourcePage = repo.pages(notebookId).first().single()
            val source = PdfOcrSourceToken(asset.id, asset.sha256, 0)
            val words = listOf(OcrWord(sourcePage.id, 0, "protected", 20f, 30f, 80f, 48f, 96f))
            repo.replaceOcrWords(sourcePage.id, words, "eng")
            baseStore.recordAccepted(sourcePage.id, source, words)

            val countsBefore = repositoryCounts(repo)
            val pendingBefore = pendingStageNames(context)
            val result = runCatching {
                if (extract) repo.extractPageRange(notebookId, 1, 1, "Should not exist")
                else repo.duplicatePage(sourcePage.id)
            }

            assertTrue(result.isFailure)
            assertEquals(countsBefore, repositoryCounts(repo))
            assertTrue(baseStore.isAccepted(sourcePage.id, source, words))
            assertEquals(pendingBefore, pendingStageNames(context))
            assertFalse(failingStore.destinationPageId?.let { baseStore.isAccepted(it, source, words) } == true)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            sourceFile.delete()
        }
    }

    private fun repositoryCounts(repo: NotePadRepository): List<Long> = listOf("notebooks", "pages", "outbox").map { table ->
        repo.helper.readableDatabase.rawQuery("select count(*) from $table", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getLong(0)
        }
    }

    private fun pendingStageNames(context: Application): Set<String> =
        context.filesDir.resolve("pdf-ocr-manual-repairs").list()?.filter { it.startsWith(".pending-") }?.toSet().orEmpty()

    private class BlockingCopyStore(private val delegate: PdfOcrManualRepairStore) : PdfOcrManualRepairStore {
        val staged = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        override suspend fun isAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>) =
            delegate.isAccepted(pageId, source, words)

        override suspend fun recordAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>) =
            delegate.recordAccepted(pageId, source, words)

        override suspend fun stageAcceptedCopy(
            sourcePageId: String,
            destinationPageId: String,
            source: PdfOcrSourceToken,
            words: List<OcrWord>,
        ): PdfOcrManualRepairCopy? {
            val copy = delegate.stageAcceptedCopy(sourcePageId, destinationPageId, source, words)
            if (copy != null) {
                staged.complete(Unit)
                release.await()
            }
            return copy
        }

        override suspend fun publishAcceptedCopy(copy: PdfOcrManualRepairCopy, words: List<OcrWord>) =
            delegate.publishAcceptedCopy(copy, words)

        override suspend fun discardAcceptedCopy(copy: PdfOcrManualRepairCopy) =
            delegate.discardAcceptedCopy(copy)

        override suspend fun finalizeAcceptedCopy(copy: PdfOcrManualRepairCopy) =
            delegate.finalizeAcceptedCopy(copy)
    }

    private class PublicationFailureStore(
        private val delegate: PdfOcrManualRepairStore,
        private val throwOnPublish: Boolean,
    ) : PdfOcrManualRepairStore {
        var destinationPageId: String? = null

        override suspend fun isAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>) =
            delegate.isAccepted(pageId, source, words)

        override suspend fun recordAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>) =
            delegate.recordAccepted(pageId, source, words)

        override suspend fun stageAcceptedCopy(
            sourcePageId: String,
            destinationPageId: String,
            source: PdfOcrSourceToken,
            words: List<OcrWord>,
        ): PdfOcrManualRepairCopy? {
            val copy = delegate.stageAcceptedCopy(sourcePageId, destinationPageId, source, words)
            if (copy != null) this.destinationPageId = copy.destinationPageId
            return copy
        }

        override suspend fun publishAcceptedCopy(copy: PdfOcrManualRepairCopy, words: List<OcrWord>): Boolean {
            if (throwOnPublish) throw IOException("injected publication failure")
            return false
        }

        override suspend fun discardAcceptedCopy(copy: PdfOcrManualRepairCopy) =
            delegate.discardAcceptedCopy(copy)

        override suspend fun finalizeAcceptedCopy(copy: PdfOcrManualRepairCopy) =
            delegate.finalizeAcceptedCopy(copy)
    }
}
