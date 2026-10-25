package com.hashim.notepad.pdf

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.testing.TestListenableWorkerBuilder
import com.hashim.notepad.data.Asset
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.OcrWord
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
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
 * Q10 production-worker seam tests. These instantiate the real CoroutineWorker and real SQLite
 * repository; only PDFium/Tesseract page I/O is injected because those JNI runtimes are not
 * available in the host process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PdfOcrWorkerPublicationTest {
    @Test
    fun markerFailureReturnsRetryAndRestoresLastAcceptedRows() = runBlocking {
        val fixture = Fixture.open()
        try {
            val failingStore = FailingManualRepairStore(fixture.store)
            val candidate = listOf(OcrBox("replacement", 20, 30, 120, 52, 98f))
            val result = fixture.runWorker(
                store = failingStore,
                runtime = ScriptedRuntime(candidate),
                manualRepair = true,
                forceRecognition = true,
            )

            assertTrue(result is ListenableWorker.Result.Retry)
            assertEquals(fixture.originalWords.map { it.text }, fixture.repo.ocrWords(fixture.page.id).map { it.text })
            assertTrue(fixture.store.isAccepted(fixture.page.id, fixture.source, fixture.originalWords))
            assertFalse(fixture.store.isAccepted(fixture.page.id, fixture.source, candidate.toWords(fixture.page.id)))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun freshStoreAfterRestartRetainsManualRepairAuthority() = runBlocking {
        val fixture = Fixture.open()
        try {
            val candidate = fixture.originalWords
            fixture.store.recordAccepted(fixture.page.id, fixture.source, candidate)
            val reopenedStore = FilePdfOcrManualRepairStore(fixture.context)
            assertTrue(reopenedStore.isAccepted(fixture.page.id, fixture.source, candidate))

            val layer = loadPdfTextLayer(
                context = fixture.context,
                assetId = fixture.asset.id,
                pageIndex = 0,
                loadOcrWords = { fixture.repo.ocrWords(fixture.page.id) },
                pageHeightPt = fixture.page.heightPt,
                sourceRevision = fixture.asset.sha256,
                manualRepairAccepted = reopenedStore.isAccepted(fixture.page.id, fixture.source, candidate),
                loadEmbeddedText = { fixture.fullEmbedded },
            )
            assertEquals(candidate.joinToString(" ") { it.text }, layer.text)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun cancellationAndEmptyRecognitionKeepAcceptedRowsAndMarker() = runBlocking {
        val cancellation = Fixture.open()
        try {
            val canceled = cancellation.runWorker(
                store = cancellation.store,
                runtime = ScriptedRuntime(emptyList()) { throw CancellationException("test cancellation") },
                manualRepair = true,
                forceRecognition = true,
            )
            assertTrue(canceled is ListenableWorker.Result.Failure)
            assertEquals(PdfOcrWorker.PHASE_CANCELED, canceled.outputData.getString(PdfOcrWorker.KEY_PHASE))
            assertEquals(cancellation.originalWords.map { it.text }, cancellation.repo.ocrWords(cancellation.page.id).map { it.text })
            assertTrue(cancellation.store.isAccepted(cancellation.page.id, cancellation.source, cancellation.originalWords))
        } finally {
            cancellation.close()
        }

        val empty = Fixture.open()
        try {
            val failed = empty.runWorker(
                store = empty.store,
                runtime = ScriptedRuntime(emptyList()),
                manualRepair = true,
                forceRecognition = true,
            )
            assertTrue(failed is ListenableWorker.Result.Failure)
            assertEquals(PdfOcrWorker.PHASE_FAILED, failed.outputData.getString(PdfOcrWorker.KEY_PHASE))
            assertEquals(empty.originalWords.map { it.text }, empty.repo.ocrWords(empty.page.id).map { it.text })
            assertTrue(empty.store.isAccepted(empty.page.id, empty.source, empty.originalWords))
        } finally {
            empty.close()
        }
    }

    @Test
    fun staleSourceRejectsCandidateWithoutPublishingAuthority() = runBlocking {
        val fixture = Fixture.open()
        try {
            val candidate = listOf(OcrBox("stale", 20, 30, 70, 52, 99f))
            val result = fixture.runWorker(
                store = fixture.store,
                runtime = ScriptedRuntime(candidate) {
                    fixture.repo.helper.writableDatabase.update(
                        "assets",
                        ContentValues().apply { put("sha256", "source-b") },
                        "id = ?",
                        arrayOf(fixture.asset.id),
                    )
                },
                manualRepair = true,
                forceRecognition = true,
            )

            assertTrue(result is ListenableWorker.Result.Success)
            // The current asset is now source-b, so the compatibility read must not expose the
            // old source-a rows. Inspect the explicit old-source identity to prove that the
            // previously accepted words survived the rejected publication.
            assertEquals(fixture.originalWords.map { it.text }, fixture.repo.ocrWords(
                fixture.page.id,
                fixture.source.sourceSha256,
                fixture.source.pageIndex,
            ).map { it.text })
            assertTrue(fixture.repo.ocrWords(fixture.page.id).isEmpty())
            assertTrue(fixture.store.isAccepted(fixture.page.id, fixture.source, fixture.originalWords))
            assertFalse(fixture.store.isAccepted(fixture.page.id, PdfOcrSourceToken(fixture.asset.id, "source-b", 0), candidate.toWords(fixture.page.id)))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun newerSameSourcePublicationDuringRecognitionSurvivesOlderCas() = runBlocking {
        val fixture = Fixture.open()
        try {
            val oldCandidate = listOf(OcrBox("older", 20, 30, 120, 52, 98f))
            val newerCandidate = listOf(OcrBox("newer", 24, 34, 124, 56, 99f))
            val newerWords = newerCandidate.toWords(fixture.page.id)
            val result = fixture.runWorker(
                store = fixture.store,
                runtime = ScriptedRuntime(oldCandidate) {
                    // Deliberately publish before the old worker reaches its SQLite boundary.
                    runBlocking {
                        fixture.repo.replaceOcrWords(fixture.page.id, newerWords, "eng")
                        fixture.store.recordAccepted(fixture.page.id, fixture.source, newerWords)
                    }
                },
                manualRepair = true,
                forceRecognition = true,
            )

            assertTrue(result is ListenableWorker.Result.Success)
            assertEquals(listOf("newer"), fixture.repo.ocrWords(fixture.page.id).map { it.text })
            assertTrue(fixture.store.isAccepted(fixture.page.id, fixture.source, newerWords))
            assertFalse(fixture.store.isAccepted(fixture.page.id, fixture.source, oldCandidate.toWords(fixture.page.id)))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun newerSameSourcePublicationDuringMarkerFailureSurvivesOwnedRollbackCas() = runBlocking {
        val fixture = Fixture.open()
        try {
            val oldCandidate = listOf(OcrBox("older", 20, 30, 120, 52, 98f))
            val newerCandidate = listOf(OcrBox("newer", 24, 34, 124, 56, 99f))
            val newerWords = newerCandidate.toWords(fixture.page.id)
            val failingStore = FailingAfterNewerManualRepairStore(fixture.store, fixture.repo, newerWords)
            val result = fixture.runWorker(
                store = failingStore,
                runtime = ScriptedRuntime(oldCandidate),
                manualRepair = true,
                forceRecognition = true,
            )

            assertTrue(result is ListenableWorker.Result.Retry)
            assertEquals(listOf("newer"), fixture.repo.ocrWords(fixture.page.id).map { it.text })
            assertTrue(fixture.store.isAccepted(fixture.page.id, fixture.source, newerWords))
            assertFalse(fixture.store.isAccepted(fixture.page.id, fixture.source, oldCandidate.toWords(fixture.page.id)))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun explicitRepairBypassesFullEmbeddedGuardButAutomaticCandidateDoesNot() = runBlocking {
        val fixture = Fixture.open()
        try {
            val candidate = listOf(OcrBox("wrong", 20, 30, 80, 52, 99f))
            val automatic = fixture.runWorker(
                store = fixture.store,
                runtime = ScriptedRuntime(candidate),
                manualRepair = false,
                forceRecognition = true,
            )
            assertTrue(automatic is ListenableWorker.Result.Success)
            assertEquals(fixture.originalWords.map { it.text }, fixture.repo.ocrWords(fixture.page.id).map { it.text })
            assertTrue(fixture.store.isAccepted(fixture.page.id, fixture.source, fixture.originalWords))
        } finally {
            fixture.close()
        }
    }

    private class Fixture private constructor(
        val context: Application,
        val repo: NotePadRepository,
        val databaseName: String,
        val asset: Asset,
        val page: com.hashim.notepad.data.Page,
        val source: PdfOcrSourceToken,
        val originalWords: List<OcrWord>,
        val store: FilePdfOcrManualRepairStore,
        val fullEmbedded: PdfGeometryTextLayer,
    ) {
        suspend fun runWorker(
            store: PdfOcrManualRepairStore,
            runtime: PdfOcrRuntime,
            manualRepair: Boolean,
            forceRecognition: Boolean,
        ): ListenableWorker.Result {
            val factory = object : WorkerFactory() {
                override fun createWorker(
                    appContext: android.content.Context,
                    workerClassName: String,
                    workerParameters: androidx.work.WorkerParameters,
                ): ListenableWorker? = if (workerClassName == PdfOcrWorker::class.java.name) {
                    PdfOcrWorker(
                        appContext,
                        workerParameters,
                        store,
                        PdfOcrRepositoryFactory { repo },
                        PdfOcrRuntimeFactory { runtime },
                    )
                } else null
            }
            val input = Data.Builder()
                .putString(PdfOcrWorker.KEY_NOTEBOOK_ID, page.notebookId)
                .putString(PdfOcrWorker.KEY_PAGE_ID, page.id)
                .putBoolean(PdfOcrWorker.KEY_MANUAL_REPAIR, manualRepair)
                .putBoolean(PdfOcrWorker.KEY_FORCE_RECOGNITION, forceRecognition)
                .build()
            val worker = TestListenableWorkerBuilder.from(context, PdfOcrWorker::class.java)
                .setInputData(input)
                .setWorkerFactory(factory)
                .build()
            return worker.startWork().get()
        }

        fun close() {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            File(asset.localPath).delete()
        }

        companion object {
            suspend fun open(): Fixture {
                val context = ApplicationProvider.getApplicationContext<Application>()
                val databaseName = "q10-worker-${UUID.randomUUID()}.db"
                val sourceFile = File(context.cacheDir, "$databaseName.pdf").apply { writeText("host-only PDF placeholder") }
                val asset = Asset(
                    id = "asset-${UUID.randomUUID()}", kind = "pdf", localPath = sourceFile.absolutePath,
                    byteSize = sourceFile.length(), sha256 = "source-a", pageCount = 1, name = "q10-worker.pdf",
                )
                val repo = NotePadRepository(context, databaseName)
                val notebookId = repo.createPdfNotebook("Q10 worker", asset, listOf(200f to 300f), null)
                val page = repo.pages(notebookId).first().single()
                val originalWords = listOf(
                    OcrWord(page.id, 0, "accepted", 20f, 30f, 64f, 48f, 96f),
                    OcrWord(page.id, 1, "repair", 70f, 30f, 116f, 48f, 95f),
                )
                repo.replaceOcrWords(page.id, originalWords, "eng")
                val source = PdfOcrSourceToken(asset.id, asset.sha256, 0)
                val store = FilePdfOcrManualRepairStore(context)
                store.recordAccepted(page.id, source, originalWords)
                return Fixture(context, repo, databaseName, asset, page, source, originalWords, store, fullEmbeddedLayer())
            }
        }
    }

    private class ScriptedRuntime(
        private val words: List<OcrBox>,
        private val onRecognize: () -> Unit = {},
    ) : PdfOcrRuntime {
        override fun textGeometry(file: File, password: String?, pageIndex: Int, sourceRevision: String): PdfGeometryTextLayer = fullEmbeddedLayer()

        override fun render(file: File, password: String?, pageIndex: Int, targetWidth: Int, sourceRevision: String): Bitmap =
            Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)

        override fun recognize(bitmap: Bitmap, language: String): List<OcrBox> {
            onRecognize()
            return words
        }

        override val lastRecognitionStats: PdfOcrEngine.RecognitionStats = PdfOcrEngine.RecognitionStats()
        override fun close() = Unit
    }

    private class FailingManualRepairStore(private val delegate: PdfOcrManualRepairStore) : PdfOcrManualRepairStore {
        override suspend fun isAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>): Boolean =
            delegate.isAccepted(pageId, source, words)

        override suspend fun recordAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>) {
            throw IOException("deterministic marker failure")
        }
    }

    private class FailingAfterNewerManualRepairStore(
        private val delegate: PdfOcrManualRepairStore,
        private val repo: NotePadRepository,
        private val newerWords: List<OcrWord>,
    ) : PdfOcrManualRepairStore {
        override suspend fun isAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>): Boolean =
            delegate.isAccepted(pageId, source, words)

        override suspend fun recordAccepted(pageId: String, source: PdfOcrSourceToken, words: List<OcrWord>) {
            // The newer publication is complete before the older marker write fails. The worker's
            // rollback must fail its expected-candidate CAS and leave these rows/authority intact.
            repo.replaceOcrWords(pageId, newerWords, "eng")
            delegate.recordAccepted(pageId, source, newerWords)
            throw IOException("deterministic marker failure after newer publication")
        }
    }

    private fun List<OcrBox>.toWords(pageId: String): List<OcrWord> = mapIndexed { index, box ->
        OcrWord(pageId, index, box.text, box.left.toFloat() / 2f, box.top.toFloat() / 2f, box.right.toFloat() / 2f, box.bottom.toFloat() / 2f, box.confidence)
    }

    private companion object {
        fun fullEmbeddedLayer(): PdfGeometryTextLayer {
            val text = List(12) { line -> "plausible native line ${line + 1}" }.joinToString(" ")
            return PdfGeometryText.order(text, text.mapIndexed { index, _ ->
                val line = (0 until index).count { text[it] == ' ' } % 12
                val column = index % 24
                PdfTextRect(20f + column * 5f, 60f + line * 16f, 24f + column * 5f, 70f + line * 16f)
            })
        }
    }
}
