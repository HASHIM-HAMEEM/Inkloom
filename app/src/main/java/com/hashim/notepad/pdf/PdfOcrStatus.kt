package com.hashim.notepad.pdf

import androidx.work.WorkInfo

/** Worker-facing status that the reader can render without coupling to the OCR engine. */
enum class PdfOcrPhase {
    QUEUED,
    RENDERING,
    RECOGNIZING,
    SAVING,
    COMPLETE,
    LOW_CONFIDENCE,
    CANCELED,
    FAILED,
}

data class PdfOcrStatus(
    val phase: PdfOcrPhase = PdfOcrPhase.QUEUED,
    val completed: Int = 0,
    val total: Int = 0,
    val currentPageId: String? = null,
    val retryCount: Int = 0,
    val lowConfidencePages: List<String> = emptyList(),
    val preservedPages: List<String> = emptyList(),
    val meanConfidence: Float? = null,
    val message: String? = null,
    val recognizedWords: Int = 0,
    val recognizedPages: Int = 0,
    val lowConfidenceTotal: Int = lowConfidencePages.size,
    val preservedTotal: Int = preservedPages.size,
) {
    val progress: Float?
        get() = total.takeIf { it > 0 }?.let { (completed.toFloat() / it).coerceIn(0f, 1f) }

    val hasQualityWarning: Boolean
        get() = phase == PdfOcrPhase.LOW_CONFIDENCE || lowConfidenceTotal > 0

    val isTerminal: Boolean
        get() = phase in setOf(PdfOcrPhase.COMPLETE, PdfOcrPhase.LOW_CONFIDENCE, PdfOcrPhase.CANCELED, PdfOcrPhase.FAILED)
}

object PdfOcrStatusCodec {
    fun phase(value: String?): PdfOcrPhase = when (value) {
        PdfOcrWorker.PHASE_RENDERING -> PdfOcrPhase.RENDERING
        PdfOcrWorker.PHASE_RECOGNIZING -> PdfOcrPhase.RECOGNIZING
        PdfOcrWorker.PHASE_SAVING -> PdfOcrPhase.SAVING
        PdfOcrWorker.PHASE_COMPLETE -> PdfOcrPhase.COMPLETE
        PdfOcrWorker.PHASE_LOW_CONFIDENCE -> PdfOcrPhase.LOW_CONFIDENCE
        PdfOcrWorker.PHASE_CANCELED -> PdfOcrPhase.CANCELED
        PdfOcrWorker.PHASE_FAILED -> PdfOcrPhase.FAILED
        else -> PdfOcrPhase.QUEUED
    }

    fun from(
        phase: String?,
        completed: Int,
        total: Int,
        currentPageId: String? = null,
        retryCount: Int = 0,
        lowConfidencePages: Array<String> = emptyArray(),
        preservedPages: Array<String> = emptyArray(),
        meanConfidence: Float? = null,
        message: String? = null,
        recognizedWords: Int = 0,
        recognizedPages: Int = 0,
        lowConfidenceTotal: Int = lowConfidencePages.size,
        preservedTotal: Int = preservedPages.size,
    ): PdfOcrStatus = PdfOcrStatus(
        phase = PdfOcrStatusCodec.phase(phase),
        completed = completed.coerceAtLeast(0),
        total = total.coerceAtLeast(0),
        currentPageId = currentPageId,
        retryCount = retryCount.coerceAtLeast(0),
        lowConfidencePages = lowConfidencePages.toList(),
        preservedPages = preservedPages.toList(),
        meanConfidence = meanConfidence?.coerceIn(0f, 100f),
        message = message,
        recognizedWords = recognizedWords.coerceAtLeast(0),
        recognizedPages = recognizedPages.coerceAtLeast(0),
        lowConfidenceTotal = maxOf(lowConfidenceTotal, lowConfidencePages.size).coerceAtLeast(0),
        preservedTotal = maxOf(preservedTotal, preservedPages.size).coerceAtLeast(0),
    )

    /** Decode the currently active progress, or terminal output once WorkManager has finished the run. */
    fun fromWorkInfo(info: WorkInfo): PdfOcrStatus {
        val data = when (info.state) {
            WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED -> info.outputData
            WorkInfo.State.CANCELLED -> if (info.outputData.keyValueMap.isEmpty()) info.progress else info.outputData
            else -> info.progress
        }
        val decoded = from(
            phase = data.getString(PdfOcrWorker.KEY_PHASE),
            completed = data.getInt(PdfOcrWorker.KEY_COMPLETED, 0),
            total = data.getInt(PdfOcrWorker.KEY_TOTAL, 0),
            currentPageId = data.getString(PdfOcrWorker.KEY_CURRENT_PAGE),
            retryCount = data.getInt(PdfOcrWorker.KEY_RETRY_COUNT, 0),
            lowConfidencePages = data.getNullableStringArray(PdfOcrWorker.KEY_LOW_CONFIDENCE_PAGES)
                ?.filterNotNull()?.toTypedArray() ?: emptyArray(),
            preservedPages = data.getNullableStringArray(PdfOcrWorker.KEY_PRESERVED_PAGES)
                ?.filterNotNull()?.toTypedArray() ?: emptyArray(),
            meanConfidence = data.getFloat(PdfOcrWorker.KEY_MEAN_CONFIDENCE, 0f).takeIf { data.keyValueMap.containsKey(PdfOcrWorker.KEY_MEAN_CONFIDENCE) },
            message = data.getString(PdfOcrWorker.KEY_MESSAGE) ?: data.getString(PdfOcrWorker.KEY_ERROR),
            recognizedWords = data.getInt(PdfOcrWorker.KEY_RECOGNIZED_WORDS, 0),
            recognizedPages = data.getInt(PdfOcrWorker.KEY_RECOGNIZED_PAGES, 0),
            lowConfidenceTotal = data.getInt(
                PdfOcrWorker.KEY_LOW_CONFIDENCE_TOTAL,
                data.getInt(PdfOcrWorker.KEY_LOW_CONFIDENCE_COUNT, 0),
            ),
            preservedTotal = data.getInt(PdfOcrWorker.KEY_PRESERVED_TOTAL, 0),
        )
        return when (info.state) {
            WorkInfo.State.CANCELLED -> decoded.copy(
                phase = PdfOcrPhase.CANCELED,
                message = decoded.message ?: "Recognition canceled; completed pages were kept",
            )
            WorkInfo.State.FAILED -> decoded.copy(
                phase = if (decoded.phase == PdfOcrPhase.CANCELED) PdfOcrPhase.CANCELED else PdfOcrPhase.FAILED,
                message = decoded.message ?: "Recognition failed",
            )
            WorkInfo.State.SUCCEEDED -> if (decoded.phase == PdfOcrPhase.QUEUED) {
                decoded.copy(phase = PdfOcrPhase.COMPLETE, message = decoded.message ?: "Recognition completed")
            } else {
                decoded
            }
            else -> decoded
        }
    }
}
