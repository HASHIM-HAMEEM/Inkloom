package com.hashim.notepad.pdf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recorded local synthetic Tesseract candidates, not real documents or Android accuracy claims. */
class PdfOcrSyntheticRoutingTest {
    private fun boxes(name: String): List<OcrBox> {
        val input = requireNotNull(javaClass.getResourceAsStream("/ocr-v46/$name.tsv"))
        return input.bufferedReader().useLines { lines ->
            lines.drop(1).mapNotNull { line ->
                val fields = line.split('\t', limit = 12)
                if (fields.size < 12 || fields[0] != "5" || fields[11].isBlank()) return@mapNotNull null
                val confidence = fields[10].toFloatOrNull() ?: return@mapNotNull null
                if (confidence < 0f) return@mapNotNull null
                val left = fields[6].toInt()
                val top = fields[7].toInt()
                OcrBox(fields[11], left, top, left + fields[8].toInt(), top + fields[9].toInt(), confidence)
            }.toList()
        }
    }

    @Test
    fun weakMixedArabicModelOnSyntheticNastaliqRoutesToInstalledUrduAndKeepsBetterCandidate() {
        val arabic = boxes("urdu_clean-ara_eng-psm3")
        val urdu = boxes("urdu_clean-urd-psm6")
        assertTrue(PdfOcrPolicy.shouldRetryWithUrdu("ara+eng", arabic, urduModelAvailable = true))
        assertTrue(PdfOcrPolicy.preferUrdu(arabic, urdu))
        assertFalse(PdfOcrPolicy.shouldRetryWithUrdu("ara+eng", arabic, urduModelAvailable = false))
    }

    @Test
    fun strongSyntheticArabicIsNotSentToAnUnnecessaryUrduRetry() {
        val arabic = boxes("arabic_clean-ara_eng-psm3")
        assertFalse(PdfOcrPolicy.shouldRetryWithUrdu("ara+eng", arabic, urduModelAvailable = true))
    }

    @Test
    fun rawSyntheticConfidenceEvidenceKeepsOverallAndScriptMeansSeparate() {
        val mixed = boxes("urdu_clean-ara_eng-psm3")
        val quality = PdfOcrPolicy.candidateQuality(mixed)

        // These are raw Tesseract TSV confidence aggregates from the checked-in fixtures, not Android accuracy.
        assertEquals(54.78f, quality.meanConfidence, 0.01f)
        assertEquals(68.70f, PdfOcrPolicy.scriptMeanConfidence(mixed, "ara"), 0.01f)
        assertTrue(quality.score in 0f..1f)
    }
}
