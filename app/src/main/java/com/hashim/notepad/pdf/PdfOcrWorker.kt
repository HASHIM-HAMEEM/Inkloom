package com.hashim.notepad.pdf

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hashim.notepad.data.OcrWord
import com.hashim.notepad.data.NotePadRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

fun interface PdfOcrRepositoryFactory {
    fun create(context: Context): NotePadRepository

    companion object {
        val production = PdfOcrRepositoryFactory { context -> NotePadRepository.get(context) }
    }
}

/**
 * Narrow production seam for worker execution. The default implementation below remains the
 * real PDFium/Tesseract path; host tests inject only page input/output, never a fake worker.
 */
interface PdfOcrRuntime : AutoCloseable {
    fun textGeometry(file: File, password: String?, pageIndex: Int, sourceRevision: String): PdfGeometryTextLayer
    fun render(file: File, password: String?, pageIndex: Int, targetWidth: Int, sourceRevision: String): android.graphics.Bitmap
    fun recognize(bitmap: android.graphics.Bitmap, language: String): List<OcrBox>
    val lastRecognitionStats: PdfOcrEngine.RecognitionStats
}

fun interface PdfOcrRuntimeFactory {
    fun create(context: Context): PdfOcrRuntime

    companion object {
        val production = PdfOcrRuntimeFactory { context -> ProductionPdfOcrRuntime(context) }
    }
}

private class ProductionPdfOcrRuntime(private val context: Context) : PdfOcrRuntime {
    private val engine = PdfOcrEngine(context)

    override fun textGeometry(file: File, password: String?, pageIndex: Int, sourceRevision: String): PdfGeometryTextLayer =
        PdfSourceCache.withSource(context, file, password, sourceRevision) { it.textGeometry(pageIndex) }

    override fun render(file: File, password: String?, pageIndex: Int, targetWidth: Int, sourceRevision: String): android.graphics.Bitmap =
        PdfSourceCache.withSource(context, file, password, sourceRevision) { it.render(pageIndex, targetWidth) }

    override fun recognize(bitmap: android.graphics.Bitmap, language: String): List<OcrBox> = engine.recognize(bitmap, language)

    override val lastRecognitionStats: PdfOcrEngine.RecognitionStats
        get() = engine.lastRecognitionStats

    override fun close() = engine.close()
}

class PdfOcrWorker @JvmOverloads constructor(
    context: Context,
    params: WorkerParameters,
    private val manualRepairStore: PdfOcrManualRepairStore = FilePdfOcrManualRepairStore(context),
    private val repositoryFactory: PdfOcrRepositoryFactory = PdfOcrRepositoryFactory.production,
    private val runtimeFactory: PdfOcrRuntimeFactory = PdfOcrRuntimeFactory.production,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val notebookId = inputData.getString(KEY_NOTEBOOK_ID) ?: return failure("Missing notebook id")
        val repo = repositoryFactory.create(applicationContext)
        val notebook = repo.notebooks().first().firstOrNull { it.id == notebookId }
            ?: return failure("Notebook not found: $notebookId")
        val pages = repo.pages(notebookId).first()
        val requestedPageId = inputData.getString(KEY_PAGE_ID)
        val forceRecognition = inputData.getBoolean(KEY_FORCE_RECOGNITION, false)
        val manualRepair = inputData.getBoolean(KEY_MANUAL_REPAIR, false)
        val pdfPages = pages.filter {
            it.kind.db == "pdf" && it.assetId != null && (requestedPageId == null || it.id == requestedPageId)
        }
        val automatic = inputData.getBoolean(KEY_AUTOMATIC, false)
        if (automatic) {
            // Background passes never surface errors: no PDF pages, or an optional model the user has not downloaded yet,
            // simply means there is nothing to do now. The reader's explicit "Recognize" still reports problems.
            val model = ocrLanguageForNotebook(notebook.language).substringBefore('+')
            val modelReady = withContext(Dispatchers.IO) { OcrModelCatalog.isAvailable(applicationContext, model) }
            if (pdfPages.isEmpty() || !modelReady) {
                Log.i(TAG, "Automatic OCR skipped notebook=$notebookId pdfPages=${pdfPages.size} model=$model ready=$modelReady")
                return Result.success(boundedStatusData(automatic = true, phase = PHASE_COMPLETE))
            }
        }
        if (pdfPages.isEmpty()) return failure("No PDF pages available for OCR in notebook=$notebookId")
        Log.i(TAG, "Starting OCR notebook=$notebookId language=${notebook.language} pages=${pdfPages.size} pageId=$requestedPageId attempt=$runAttemptCount abis=${android.os.Build.SUPPORTED_ABIS.joinToString()}")
        var recognizedWords = 0
        var recognizedPages = 0
        var retryCount = 0
        var meanConfidenceTotal = 0f
        var qualityPages = 0
        var lowConfidenceTotal = 0
        var preservedTotal = 0
        val lowConfidencePages = mutableListOf<String>()
        val preservedPages = mutableListOf<String>()
        val stamps = OcrResultStamps(File(applicationContext.cacheDir, "ocr-result-stamps"))
        val ocrLanguage = ocrLanguageForNotebook(notebook.language)
        var activePageId: String? = null
        var activeSourceSha = ""
        var activePageIndex = 0
        try {
            runtimeFactory.create(applicationContext).use { runtime ->
            pdfPages.forEachIndexed { pageOrder, page ->
                if (isStopped) {
                    emitCancellationProgress(lowConfidenceTotal, lowConfidencePages, preservedTotal, preservedPages)
                    return cancellationFailure("OCR canceled before page=${page.id}", lowConfidenceTotal, lowConfidencePages, preservedTotal, preservedPages)
                }
                val assetId = page.assetId ?: return failure("PDF page=${page.id} has no asset")
                val asset = repo.asset(assetId) ?: return failure("PDF asset not found id=$assetId page=${page.id}")
                val pageIndex = page.pdfPageIndex ?: pages.indexOf(page)
                activePageId = page.id
                activeSourceSha = asset.sha256
                activePageIndex = pageIndex
                val sourceToken = PdfOcrSourceToken(asset.id, asset.sha256, pageIndex)
                val embeddedLayer = withContext(PdfiumDispatcher.dispatcher) {
                    runtime.textGeometry(
                        File(asset.localPath),
                        PdfPasswordVault(applicationContext).read(asset.id),
                        pageIndex,
                        asset.sha256,
                    )
                }
                val embedded = embeddedLayer.text
                val scannedPage = OcrMixedPage.needsRecognition(embeddedLayer, page.heightPt)
                // Only words accepted for this exact asset SHA/page index participate in skip and
                // quality policy. Legacy/null-provenance rows are deliberately invisible here.
                val existingWords = repo.ocrWords(page.id, asset.sha256, pageIndex)
                val currentResult = stamps.isCurrent(page.id, asset.sha256, pageIndex, ocrLanguage, existingWords)
                val hasOcrWords = scannedPage && currentResult
                if (PdfOcrPolicy.shouldSkipPage(scannedPage, hasOcrWords, forceRecognition)) {
                    recognizedWords += existingWords.size
                    if (existingWords.isNotEmpty()) recognizedPages++
                    setProgress(boundedStatusData(completed = pageOrder + 1, total = pdfPages.size))
                    return@forEachIndexed
                }
                val targetDpi = PdfOcrPolicy.renderDpi(notebook.language)
                val targetWidth = (page.widthPt * targetDpi / 72f).roundToInt().coerceIn(256, 4096)
                Log.i(TAG, "Rendering OCR page=${page.id} width=$targetWidth dpi=$targetDpi")
                setProgress(
                    boundedStatusData(
                        phase = PHASE_RENDERING,
                        currentPageId = page.id,
                        completed = pageOrder,
                        total = pdfPages.size,
                        retryCount = retryCount,
                        lowConfidenceTotal = lowConfidenceTotal,
                        lowConfidencePages = lowConfidencePages,
                        preservedTotal = preservedTotal,
                        preservedPages = preservedPages,
                    ),
                )
                val bitmap = withContext(PdfiumDispatcher.dispatcher) {
                    runtime.render(
                        File(asset.localPath),
                        PdfPasswordVault(applicationContext).read(asset.id),
                        pageIndex,
                        targetWidth,
                        asset.sha256,
                    )
                }
                val bitmapWidth = bitmap.width
                val bitmapHeight = bitmap.height
                val boxes = try {
                    setProgress(
                        boundedStatusData(
                            phase = PHASE_RECOGNIZING,
                            currentPageId = page.id,
                            completed = pageOrder,
                            total = pdfPages.size,
                            retryCount = retryCount,
                            lowConfidenceTotal = lowConfidenceTotal,
                            lowConfidencePages = lowConfidencePages,
                            preservedTotal = preservedTotal,
                            preservedPages = preservedPages,
                        ),
                    )
                    withContext(Dispatchers.Default) { runtime.recognize(bitmap, ocrLanguageForNotebook(notebook.language)) }
                } finally {
                    bitmap.recycle()
                }
                retryCount += runtime.lastRecognitionStats.retryCount
                val candidateBoxes = boxes.filter { it.text.isNotBlank() && it.right > it.left && it.bottom > it.top && it.confidence.isFinite() }
                val words = candidateBoxes.mapIndexed { index, box ->
                    val rect = OcrGeometry.bitmapRectToPdf(
                        box.left, box.top, box.right, box.bottom, bitmapWidth, bitmapHeight,
                        page.widthPt, page.heightPt,
                    )
                    OcrWord(page.id, index, box.text, rect.left, rect.top, rect.right, rect.bottom, box.confidence)
                }
                if (words.isEmpty()) {
                    stamps.record(page.id, asset.sha256, pageIndex, ocrLanguage, "empty", message = "Previous OCR words retained")
                }
                if (PdfOcrPolicy.shouldFailWhenNoWords(requestedPageId != null, words.size)) {
                    return Result.failure(
                        boundedStatusData(
                            phase = PHASE_FAILED,
                            completed = pageOrder,
                            total = pdfPages.size,
                            currentPageId = page.id,
                            retryCount = retryCount,
                            lowConfidenceTotal = lowConfidenceTotal,
                            lowConfidencePages = lowConfidencePages,
                            preservedTotal = preservedTotal,
                            preservedPages = preservedPages,
                            recognizedWords = recognizedWords,
                            recognizedPages = recognizedPages,
                            error = "No text found on the requested page",
                        ),
                    )
                }
                val pageQuality = PdfOcrPolicy.candidateQuality(candidateBoxes, ocrLanguageForNotebook(notebook.language))
                if (words.isNotEmpty()) {
                    val persistCandidate = shouldPersistCandidate(
                        embeddedText = embedded,
                        existingWords = existingWords,
                        candidate = candidateBoxes,
                        language = ocrLanguageForNotebook(notebook.language),
                        embeddedNeedsOcr = scannedPage,
                        candidateInPageCoordinates = words.map { word ->
                            OcrBox(word.text, word.left.toInt(), word.top.toInt(), word.right.toInt(), word.bottom.toInt(), word.confidence)
                        },
                        repairLegacyGeometry = !currentResult,
                        manualRepair = manualRepair,
                    )
                    if (!persistCandidate) {
                        stamps.record(page.id, asset.sha256, pageIndex, ocrLanguage, "preserved", message = "Candidate did not replace existing text")
                        preservedTotal++
                        addStatusSample(preservedPages, page.id)
                        Log.i(TAG, "Preserved existing text layer/page OCR page=${page.id}")
                    } else {
                        // Keep the DB replacement and manual marker as one serialized publication boundary.
                        // Recognition/PDFium work remains outside this lock. The repository CAS also protects
                        // against non-worker writers and same-page source changes that do not take this lock.
                        val applied = publicationMutex(repo, page.id).withLock {
                            currentCoroutineContext().ensureActive()
                            if (isStopped) throw CancellationException("OCR canceled before publication page=${page.id}")
                            val committed = repo.replaceOcrWordsIfSource(
                                page.id,
                                asset.sha256,
                                pageIndex,
                                words,
                                notebook.language,
                                expectedWords = existingWords,
                            )
                            if (!committed) {
                                false
                            } else {
                                if (manualRepair) {
                                    try {
                                        // Publish only after the real SQLite replacement commits. Workers for
                                        // this page cannot interleave another row/marker publication here.
                                        manualRepairStore.recordAccepted(page.id, sourceToken, words)
                                    } catch (cancelled: CancellationException) {
                                        // A cancellation is not a marker persistence failure and must not be
                                        // converted into a generic retry or roll back another worker's rows.
                                        throw cancelled
                                    } catch (error: Throwable) {
                                        // Roll back only when this exact source still owns this exact candidate.
                                        // A newer same-source publication fails this expected-word CAS and survives.
                                        runCatching {
                                            withContext(NonCancellable) {
                                                repo.replaceOcrWordsIfSource(
                                                    page.id,
                                                    asset.sha256,
                                                    pageIndex,
                                                    existingWords,
                                                    notebook.language,
                                                    expectedWords = words,
                                                )
                                            }
                                        }.onFailure { restoreError ->
                                            Log.e(TAG, "Could not restore previous OCR words after marker failure page=${page.id}", restoreError)
                                        }
                                        throw ManualRepairPersistenceException(page.id, error)
                                    }
                                }
                                true
                            }
                        }
                        if (!applied) {
                            stamps.record(page.id, asset.sha256, pageIndex, ocrLanguage, "preserved", message = "PDF source changed while OCR was running")
                            preservedTotal++
                            addStatusSample(preservedPages, page.id)
                            Log.i(TAG, "Discarded OCR candidate after PDF source changed page=${page.id}")
                        } else {
                            stamps.record(page.id, asset.sha256, pageIndex, ocrLanguage,
                                if (PdfOcrPolicy.isLowConfidence(candidateBoxes)) "partial" else "complete", acceptedWords = words)
                            recognizedWords += words.size
                            recognizedPages++
                            if (candidateBoxes.isNotEmpty()) {
                                meanConfidenceTotal += pageQuality.meanConfidence
                                qualityPages++
                            }
                            if (PdfOcrPolicy.isLowConfidence(candidateBoxes)) {
                                lowConfidenceTotal++
                                addStatusSample(lowConfidencePages, page.id)
                            }
                        }
                    }
                }
                Log.i(TAG, "OCR page=${page.id} words=${words.size} language=${notebook.language}")
                setProgress(
                    boundedStatusData(
                        phase = PHASE_SAVING,
                        currentPageId = page.id,
                        completed = pageOrder + 1,
                        total = pdfPages.size,
                        retryCount = retryCount,
                        lowConfidenceTotal = lowConfidenceTotal,
                        lowConfidencePages = lowConfidencePages,
                        preservedTotal = preservedTotal,
                        preservedPages = preservedPages,
                        recognizedWords = recognizedWords,
                        recognizedPages = recognizedPages,
                        meanConfidence = if (qualityPages == 0) null else meanConfidenceTotal / qualityPages,
                    ),
                )
            }
            }
        } catch (error: Throwable) {
            Log.e(TAG, "OCR failed notebook=$notebookId pageId=$requestedPageId language=${notebook.language}", error)
            activePageId?.let { pageId ->
                runCatching { stamps.record(pageId, activeSourceSha, activePageIndex, ocrLanguage, "failed", message = error.message) }
            }
            if (error is ManualRepairPersistenceException) {
                Log.e(TAG, "Manual OCR authority was not persisted; retrying page=${error.pageId}", error.cause)
                return Result.retry()
            }
            if (isStopped || error is CancellationException) {
                emitCancellationProgress(lowConfidenceTotal, lowConfidencePages, preservedTotal, preservedPages)
                return cancellationFailure("OCR canceled; completed pages were kept", lowConfidenceTotal, lowConfidencePages, preservedTotal, preservedPages)
            }
            return Result.failure(
                boundedStatusData(
                    phase = PHASE_FAILED,
                    automatic = automatic,
                    retryCount = retryCount,
                    lowConfidenceTotal = lowConfidenceTotal,
                    lowConfidencePages = lowConfidencePages,
                    preservedTotal = preservedTotal,
                    preservedPages = preservedPages,
                    error = error.message ?: error.javaClass.simpleName,
                ),
            )
        }
        return Result.success(
            boundedStatusData(
                phase = if (lowConfidenceTotal == 0) PHASE_COMPLETE else PHASE_LOW_CONFIDENCE,
                automatic = automatic,
                completed = pdfPages.size,
                total = pdfPages.size,
                retryCount = retryCount,
                lowConfidenceTotal = lowConfidenceTotal,
                lowConfidencePages = lowConfidencePages,
                preservedTotal = preservedTotal,
                preservedPages = preservedPages,
                recognizedWords = recognizedWords,
                recognizedPages = recognizedPages,
                meanConfidence = if (qualityPages == 0) 0f else meanConfidenceTotal / qualityPages,
                message = if (lowConfidenceTotal == 0) "Recognition completed" else "Recognition completed; review or retry low-confidence pages",
            ),
        )
    }

    private class ManualRepairPersistenceException(
        val pageId: String,
        cause: Throwable,
    ) : IllegalStateException("Manual OCR authority could not be persisted for page=$pageId", cause)

    companion object {
        private const val TAG = "PdfOcrWorker"
        const val KEY_NOTEBOOK_ID = "notebook_id"
        const val KEY_PAGE_ID = "page_id"
        const val KEY_FORCE_RECOGNITION = "force_recognition"
        const val KEY_MANUAL_REPAIR = "manual_repair"
        const val KEY_COMPLETED = "completed"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        const val KEY_RECOGNIZED_WORDS = "recognized_words"
        const val KEY_RECOGNIZED_PAGES = "recognized_pages"
        const val KEY_AUTOMATIC = "automatic"
        const val KEY_PHASE = "phase"
        const val KEY_CURRENT_PAGE = "current_page"
        const val KEY_RETRY_COUNT = "retry_count"
        const val KEY_LOW_CONFIDENCE_COUNT = "low_confidence_count"
        const val KEY_LOW_CONFIDENCE_TOTAL = "low_confidence_total"
        const val KEY_LOW_CONFIDENCE_PAGES = "low_confidence_pages"
        const val KEY_PRESERVED_TOTAL = "preserved_total"
        const val KEY_PRESERVED_PAGES = "preserved_pages"
        const val KEY_MEAN_CONFIDENCE = "mean_confidence"
        const val KEY_MESSAGE = "message"
        const val PHASE_RENDERING = "rendering"
        const val PHASE_RECOGNIZING = "recognizing"
        const val PHASE_SAVING = "saving"
        const val PHASE_COMPLETE = "complete"
        const val PHASE_LOW_CONFIDENCE = "low_confidence"
        const val PHASE_CANCELED = "canceled"
        const val PHASE_FAILED = "failed"
        const val MAX_STATUS_SAMPLE_IDS = 32
        const val MAX_STATUS_ID_CHARS = 64
        const val MAX_STATUS_TEXT_CHARS = 512
        private const val PUBLICATION_STRIPE_COUNT = 64
        private val publicationLocks = Array(PUBLICATION_STRIPE_COUNT) { Mutex() }
        private val BUNDLED_MODELS = setOf("eng", "ara", "urd")

        private fun publicationMutex(repo: NotePadRepository, pageId: String): Mutex {
            val key = "${repo.publicationDatabaseKey}\u0000$pageId"
            return publicationLocks[(key.hashCode() and Int.MAX_VALUE) % PUBLICATION_STRIPE_COUNT]
        }

        internal fun shouldPersistCandidate(
            embeddedText: String,
            existingWords: List<com.hashim.notepad.data.OcrWord>,
            candidate: List<OcrBox>,
            language: String,
            embeddedNeedsOcr: Boolean = false,
            candidateInPageCoordinates: List<OcrBox> = candidate,
            repairLegacyGeometry: Boolean = false,
            manualRepair: Boolean = false,
        ): Boolean {
            if (manualRepair) return PdfOcrManualRepairPolicy.shouldPersistCandidate(true, candidate)
            if (!embeddedNeedsOcr && !PdfOcrPolicy.shouldPersistOverEmbeddedText(embeddedText, candidate)) return false
            if (candidate.isEmpty()) return false
            if (repairLegacyGeometry && existingWords.isNotEmpty() &&
                candidateInPageCoordinates.all { it.right > it.left && it.bottom > it.top } &&
                existingWords.map { it.text }.sorted() == candidate.map { it.text }.sorted()) return true
            return if (existingWords.isNotEmpty()) {
                // Both geometry sets must be in PDF points. Comparing bitmap pixels against stored points is invalid.
                PdfOcrPolicy.shouldReplaceExistingOcr(existingWords, candidateInPageCoordinates, language)
            } else {
                true
            }
        }

        /** Keep WorkManager payloads safely below Data's 10 KiB limit, even for very large OCR books. */
        internal fun boundedStatusData(
            phase: String? = null,
            completed: Int? = null,
            total: Int? = null,
            currentPageId: String? = null,
            retryCount: Int? = null,
            lowConfidenceTotal: Int = 0,
            lowConfidencePages: List<String> = emptyList(),
            preservedTotal: Int = 0,
            preservedPages: List<String> = emptyList(),
            recognizedWords: Int? = null,
            recognizedPages: Int? = null,
            meanConfidence: Float? = null,
            message: String? = null,
            error: String? = null,
            automatic: Boolean? = null,
        ): Data {
            val builder = Data.Builder()
            phase?.let { builder.putString(KEY_PHASE, boundedText(it)) }
            completed?.let { builder.putInt(KEY_COMPLETED, it.coerceAtLeast(0)) }
            total?.let { builder.putInt(KEY_TOTAL, it.coerceAtLeast(0)) }
            currentPageId?.let { builder.putString(KEY_CURRENT_PAGE, boundedId(it)) }
            retryCount?.let { builder.putInt(KEY_RETRY_COUNT, it.coerceAtLeast(0)) }
            builder.putInt(KEY_LOW_CONFIDENCE_COUNT, lowConfidenceTotal.coerceAtLeast(0))
            builder.putInt(KEY_LOW_CONFIDENCE_TOTAL, lowConfidenceTotal.coerceAtLeast(0))
            builder.putStringArray(KEY_LOW_CONFIDENCE_PAGES, boundedSamples(lowConfidencePages))
            builder.putInt(KEY_PRESERVED_TOTAL, preservedTotal.coerceAtLeast(0))
            builder.putStringArray(KEY_PRESERVED_PAGES, boundedSamples(preservedPages))
            recognizedWords?.let { builder.putInt(KEY_RECOGNIZED_WORDS, it.coerceAtLeast(0)) }
            recognizedPages?.let { builder.putInt(KEY_RECOGNIZED_PAGES, it.coerceAtLeast(0)) }
            meanConfidence?.let { builder.putFloat(KEY_MEAN_CONFIDENCE, it.coerceIn(0f, 100f)) }
            message?.let { builder.putString(KEY_MESSAGE, boundedText(it)) }
            error?.let { builder.putString(KEY_ERROR, boundedText(it)) }
            automatic?.let { builder.putBoolean(KEY_AUTOMATIC, it) }
            return builder.build()
        }

        private fun boundedSamples(ids: List<String>): Array<String?> =
            ids.asSequence().filter { it.length <= MAX_STATUS_ID_CHARS }
                .take(MAX_STATUS_SAMPLE_IDS).toList().toTypedArray<String?>()

        private fun boundedId(value: String): String = boundedText(value, MAX_STATUS_ID_CHARS)

        private fun boundedText(value: String, limit: Int = MAX_STATUS_TEXT_CHARS): String =
            value.take(limit)

        /** Same unique name the reader uses, so its progress bar shows background work too. */
        fun uniqueWorkName(notebookId: String) = "pdf-ocr-$notebookId"

        /**
         * Background OCR for a newly imported or newly synced PDF notebook. Only scanned pages without OCR words are
         * processed (force = false), it waits until the battery is not low, and KEEP never cancels a manual run.
         */
        fun enqueueAutomatic(context: Context, notebookId: String) {
            val request = OneTimeWorkRequestBuilder<PdfOcrWorker>()
                .setInputData(
                    Data.Builder().putString(KEY_NOTEBOOK_ID, notebookId)
                        .putBoolean(KEY_FORCE_RECOGNITION, false).putBoolean(KEY_AUTOMATIC, true).build(),
                )
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(uniqueWorkName(notebookId), ExistingWorkPolicy.KEEP, request)
        }
    }

    private fun failure(message: String, phase: String = PHASE_FAILED): Result {
        Log.e(TAG, message)
        return Result.failure(boundedStatusData(phase = phase, error = message))
    }

    private fun addStatusSample(target: MutableList<String>, pageId: String) {
        if (target.size < MAX_STATUS_SAMPLE_IDS && pageId.length <= MAX_STATUS_ID_CHARS) target += pageId
    }

    private suspend fun emitCancellationProgress(
        lowConfidenceTotal: Int,
        lowConfidencePages: List<String>,
        preservedTotal: Int,
        preservedPages: List<String>,
    ) {
        withContext(NonCancellable) {
            runCatching {
                setProgress(
                    boundedStatusData(
                        phase = PHASE_CANCELED,
                        lowConfidenceTotal = lowConfidenceTotal,
                        lowConfidencePages = lowConfidencePages,
                        preservedTotal = preservedTotal,
                        preservedPages = preservedPages,
                        message = "Recognition canceled; completed pages were kept",
                    ),
                )
            }
        }
    }

    private fun cancellationFailure(
        message: String,
        lowConfidenceTotal: Int,
        lowConfidencePages: List<String>,
        preservedTotal: Int,
        preservedPages: List<String>,
    ): Result = Result.failure(
        boundedStatusData(
            phase = PHASE_CANCELED,
            lowConfidenceTotal = lowConfidenceTotal,
            lowConfidencePages = lowConfidencePages,
            preservedTotal = preservedTotal,
            preservedPages = preservedPages,
            message = message,
            error = message,
        ),
    )
}
