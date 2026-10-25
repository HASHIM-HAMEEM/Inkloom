package com.hashim.notepad.pdf

import com.hashim.notepad.data.OcrWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfOcrWorkerContractTest {
    @Test
    fun workerKeepsUsableEmbeddedLayerEvenWhenForcedCandidateHasText() {
        val candidate = listOf(OcrBox("noise", 0, 0, 40, 20, 99f))
        assertFalse(
            PdfOcrWorker.shouldPersistCandidate(
                embeddedText = "A complete embedded PDF text layer with enough context",
                existingWords = emptyList(),
                candidate = candidate,
                language = "eng",
            ),
        )
    }

    @Test
    fun onlyExplicitManualRepairBypassesEmbeddedGuardForValidCandidate() {
        val candidate = listOf(OcrBox("deliberate", 0, 0, 40, 20, 99f))
        assertTrue(
            PdfOcrWorker.shouldPersistCandidate(
                embeddedText = "A complete embedded PDF text layer with enough context",
                existingWords = emptyList(),
                candidate = candidate,
                language = "eng",
                manualRepair = true,
            ),
        )
        assertFalse(
            PdfOcrWorker.shouldPersistCandidate(
                embeddedText = "A complete embedded PDF text layer with enough context",
                existingWords = emptyList(),
                candidate = candidate,
                language = "eng",
                manualRepair = false,
            ),
        )
        assertFalse(PdfOcrManualRepairPolicy.shouldPersistCandidate(true, emptyList()))
    }

    @Test
    fun workerKeepsExistingOcrWhenRetryIsWeakerAndAcceptsMeaningfullyStrongerRetry() {
        val existing = listOf(OcrWord("page", 0, "العربية", 0f, 0f, 50f, 20f, 93f))
        val weak = listOf(OcrBox("عع", 0, 0, 50, 20, 35f))
        val strong = listOf(
            OcrBox("العربية", 0, 0, 50, 20, 99f),
            OcrBox("لغة", 55, 0, 90, 20, 98f),
        )
        assertFalse(PdfOcrWorker.shouldPersistCandidate("", existing, weak, "ara+eng"))
        assertTrue(PdfOcrWorker.shouldPersistCandidate("", existing, strong, "ara+eng"))
    }

    @Test
    fun workerStatusKeysKeepCancellationAndQualitySignalsStable() {
        assertTrue(PdfOcrWorker.KEY_LOW_CONFIDENCE_PAGES.isNotBlank())
        assertTrue(PdfOcrWorker.KEY_PRESERVED_PAGES.isNotBlank())
        assertTrue(PdfOcrWorker.KEY_LOW_CONFIDENCE_TOTAL.isNotBlank())
        assertTrue(PdfOcrWorker.KEY_PRESERVED_TOTAL.isNotBlank())
        assertTrue(PdfOcrWorker.PHASE_CANCELED.isNotBlank())
        assertTrue(PdfOcrWorker.PHASE_LOW_CONFIDENCE.isNotBlank())
    }

    @Test
    fun largeBookStatusPayloadIsBoundedAndRetainsTotals() {
        val ids = List(400) { "page-$it-550e8400-e29b-41d4-a716-446655440000" }
        val payload = PdfOcrWorker.boundedStatusData(
            phase = PdfOcrWorker.PHASE_LOW_CONFIDENCE,
            completed = 400,
            total = 400,
            lowConfidenceTotal = 377,
            lowConfidencePages = ids,
            preservedTotal = 123,
            preservedPages = ids,
            error = "x".repeat(100_000),
            message = "y".repeat(100_000),
        )

        assertTrue(payload.toByteArray().size < 10_240)
        assertEquals(PdfOcrWorker.MAX_STATUS_SAMPLE_IDS, payload.getStringArray(PdfOcrWorker.KEY_LOW_CONFIDENCE_PAGES)!!.size)
        assertEquals(377, payload.getInt(PdfOcrWorker.KEY_LOW_CONFIDENCE_TOTAL, 0))
        assertEquals(123, payload.getInt(PdfOcrWorker.KEY_PRESERVED_TOTAL, 0))
        assertTrue(payload.getString(PdfOcrWorker.KEY_ERROR)!!.length <= PdfOcrWorker.MAX_STATUS_TEXT_CHARS)
        assertTrue(payload.getString(PdfOcrWorker.KEY_MESSAGE)!!.length <= PdfOcrWorker.MAX_STATUS_TEXT_CHARS)
    }
}
