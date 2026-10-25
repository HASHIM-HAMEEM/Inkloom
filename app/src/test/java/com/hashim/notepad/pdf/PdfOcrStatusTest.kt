package com.hashim.notepad.pdf

import androidx.work.Data
import androidx.work.WorkInfo
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfOcrStatusTest {
    @Test
    fun statusCodecExposesProgressAndQualityWarning() {
        val status = PdfOcrStatusCodec.from(
            phase = PdfOcrWorker.PHASE_LOW_CONFIDENCE,
            completed = 2,
            total = 4,
            currentPageId = "p3",
            retryCount = 2,
            lowConfidencePages = arrayOf("p3"),
            preservedPages = arrayOf("p1"),
            meanConfidence = 54.5f,
            message = "Review or retry",
        )
        assertEquals(PdfOcrPhase.LOW_CONFIDENCE, status.phase)
        assertEquals(0.5f, status.progress!!, 0f)
        assertTrue(status.hasQualityWarning)
        assertTrue(status.isTerminal)
        assertEquals(listOf("p1"), status.preservedPages)
        assertEquals(2, status.retryCount)
    }

    @Test
    fun statusDoesNotInventProgressWhenTotalIsUnknown() {
        val status = PdfOcrStatus(completed = 1, total = 0)
        assertEquals(null, status.progress)
        assertFalse(status.isTerminal)
        assertEquals(PdfOcrPhase.QUEUED, PdfOcrStatusCodec.phase("unknown"))
    }

    @Test
    fun statusCodecPreservesDefaultedTotalsAndRecognizedCounts() {
        val status = PdfOcrStatusCodec.from(
            phase = PdfOcrWorker.PHASE_COMPLETE,
            completed = 4,
            total = 4,
            recognizedWords = 91,
            recognizedPages = 3,
            lowConfidenceTotal = 17,
            preservedTotal = 12,
        )
        assertEquals(91, status.recognizedWords)
        assertEquals(3, status.recognizedPages)
        assertEquals(17, status.lowConfidenceTotal)
        assertEquals(12, status.preservedTotal)
    }

    @Test
    fun fromWorkInfoUsesTerminalOutputAndCanceledStateIsAuthoritativeWhenOutputMissing() {
        val output = PdfOcrWorker.boundedStatusData(
            phase = PdfOcrWorker.PHASE_COMPLETE,
            completed = 4,
            total = 4,
            recognizedWords = 91,
            recognizedPages = 3,
        )
        val succeeded = WorkInfo(
            id = UUID.randomUUID(), state = WorkInfo.State.SUCCEEDED, tags = emptySet(),
            outputData = output, progress = Data.EMPTY,
        )
        val canceled = WorkInfo(
            id = UUID.randomUUID(), state = WorkInfo.State.CANCELLED, tags = emptySet(),
            outputData = Data.EMPTY, progress = Data.EMPTY,
        )

        assertEquals(PdfOcrPhase.COMPLETE, PdfOcrStatusCodec.fromWorkInfo(succeeded).phase)
        assertEquals(91, PdfOcrStatusCodec.fromWorkInfo(succeeded).recognizedWords)
        assertEquals(PdfOcrPhase.CANCELED, PdfOcrStatusCodec.fromWorkInfo(canceled).phase)
        assertTrue(PdfOcrStatusCodec.fromWorkInfo(canceled).isTerminal)
    }

    @Test
    fun fromWorkInfoFailedStateRemainsFailedEvenWhenOutputIsMissing() {
        val failed = WorkInfo(
            id = UUID.randomUUID(), state = WorkInfo.State.FAILED, tags = emptySet(),
            outputData = Data.EMPTY, progress = Data.EMPTY,
        )
        assertEquals(PdfOcrPhase.FAILED, PdfOcrStatusCodec.fromWorkInfo(failed).phase)
        assertTrue(PdfOcrStatusCodec.fromWorkInfo(failed).isTerminal)
    }

    @Test
    fun failedOutputPreservesExplicitCanceledPhaseAndCanceledProgressCarriesCounts() {
        val canceledOutput = PdfOcrWorker.boundedStatusData(
            phase = PdfOcrWorker.PHASE_CANCELED,
            completed = 3,
            total = 5,
            lowConfidenceTotal = 2,
            preservedTotal = 4,
            message = "Recognition canceled; completed pages were kept",
        )
        val failedCancellation = WorkInfo(
            id = UUID.randomUUID(), state = WorkInfo.State.FAILED, tags = emptySet(),
            outputData = canceledOutput, progress = Data.EMPTY,
        )
        assertEquals(PdfOcrPhase.CANCELED, PdfOcrStatusCodec.fromWorkInfo(failedCancellation).phase)
        assertEquals(2, PdfOcrStatusCodec.fromWorkInfo(failedCancellation).lowConfidenceTotal)
        assertEquals(4, PdfOcrStatusCodec.fromWorkInfo(failedCancellation).preservedTotal)

        val progress = PdfOcrWorker.boundedStatusData(
            phase = PdfOcrWorker.PHASE_CANCELED,
            completed = 3,
            total = 5,
            lowConfidenceTotal = 2,
            preservedTotal = 4,
        )
        val canceled = WorkInfo(
            id = UUID.randomUUID(), state = WorkInfo.State.CANCELLED, tags = emptySet(),
            outputData = Data.EMPTY, progress = progress,
        )
        val status = PdfOcrStatusCodec.fromWorkInfo(canceled)
        assertEquals(PdfOcrPhase.CANCELED, status.phase)
        assertEquals(3, status.completed)
        assertEquals(2, status.lowConfidenceTotal)
        assertEquals(4, status.preservedTotal)
    }

    @Test
    fun nullableStatusArraysDropNullSamplesWithoutLosingAuthoritativeTotals() {
        val data = Data.Builder()
            .putString(PdfOcrWorker.KEY_PHASE, PdfOcrWorker.PHASE_LOW_CONFIDENCE)
            .putStringArray(PdfOcrWorker.KEY_LOW_CONFIDENCE_PAGES, arrayOf("p1", null))
            .putStringArray(PdfOcrWorker.KEY_PRESERVED_PAGES, arrayOf(null, "p2"))
            .putInt(PdfOcrWorker.KEY_LOW_CONFIDENCE_TOTAL, 9)
            .putInt(PdfOcrWorker.KEY_PRESERVED_TOTAL, 8)
            .build()
        val info = WorkInfo(
            id = UUID.randomUUID(), state = WorkInfo.State.SUCCEEDED, tags = emptySet(),
            outputData = data, progress = Data.EMPTY,
        )
        val status = PdfOcrStatusCodec.fromWorkInfo(info)
        assertEquals(listOf("p1"), status.lowConfidencePages)
        assertEquals(listOf("p2"), status.preservedPages)
        assertEquals(9, status.lowConfidenceTotal)
        assertEquals(8, status.preservedTotal)
    }
}
