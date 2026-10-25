package com.hashim.notepad.pdf

import com.hashim.notepad.data.OcrWord
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OcrMixedPageTest {
    private fun header(): PdfGeometryTextLayer {
        val text = "A substantial selectable document header"
        return PdfGeometryText.order(text, text.mapIndexed { index, _ ->
            PdfTextRect(20f + index * 5, 30f, 25f + index * 5, 40f)
        })
    }

    @Test fun substantialHeaderDoesNotSuppressBodyRecognition() {
        val layer = header()
        assertTrue(OcrMixedPage.isUsable(layer))
        assertTrue(OcrMixedPage.needsRecognition(layer, 842f))
    }

    @Test fun distributedEmbeddedBodyRemainsAuthoritative() {
        val text = "Valid embedded text across many lines survives intact"
        val boxes = text.mapIndexed { index, _ ->
            PdfTextRect(20f + index % 5 * 5, 150f + index / 5 * 40, 25f + index % 5 * 5, 160f + index / 5 * 40)
        }
        val layer = PdfGeometryText.order(text, boxes)
        assertFalse(OcrMixedPage.needsRecognition(layer, 842f))
        assertSame(layer, preferOcrTextLayer(listOf(OcrWord("p", 0, "garbage", 20f, 200f, 100f, 214f, 25f)), 842f) { layer })
    }

    @Test fun mixedLayerAddsSearchableBodyAndPreservesHeaderGeometry() {
        val embedded = header()
        val body = OcrWord("p", 0, "کتاب", 20f, 250f, 100f, 270f, 90f)
        val layer = preferOcrTextLayer(listOf(body), 842f) { embedded }
        assertTrue(layer.text.startsWith(embedded.text))
        val hit = findPdfTextHits("p", 0, layer, "کتاب").single()
        assertEquals("کتاب", layer.text.substring(hit.matchStart, hit.matchEnd))
        assertEquals(listOf(PdfTextRect(20f, 250f, 100f, 270f)), hit.rects)
        val headerHit = findPdfTextHits("p", 0, layer, "substantial").single()
        assertEquals(embedded.rectsForRange(2, 13), headerHit.rects)
    }

    @Test fun duplicateHeaderHypothesisAndWeakBodyAreNotAdded() {
        val embedded = header()
        val duplicate = OcrWord("p", 0, "wrong header", 20f, 30f, 200f, 40f, 99f)
        val weak = OcrWord("p", 1, "weak", 20f, 300f, 60f, 310f, 5f)
        assertSame(embedded, preferOcrTextLayer(listOf(duplicate, weak), 842f) { embedded })
    }

    @Test fun partialOverlapWithOneHeaderGlyphCannotSuppressBodyWord() {
        val embedded = header()
        val body = OcrWord("p", 0, "adjacent body", 20f, 35f, 180f, 80f, 92f)
        val layer = preferOcrTextLayer(listOf(body), 842f) { embedded }
        assertEquals(1, findPdfTextHits("p", 0, layer, "adjacent body").size)
        assertTrue(layer.text.contains(embedded.text))
    }

    @Test fun blankPageRequestsRecognitionAndMissingDimensionsKeepCompatibility() {
        assertTrue(OcrMixedPage.needsRecognition(PdfGeometryTextLayer("", emptyList()), 842f))
        val embedded = header()
        assertSame(embedded, preferOcrTextLayer(listOf(OcrWord("p", 0, "body", 20f, 250f, 100f, 270f, 90f))) { embedded })
    }

    @Test fun workerMayPersistBodyOverHeaderWithoutDiscardingHeader() {
        val candidate = listOf(OcrBox("body", 20, 250, 100, 270, 90f))
        assertTrue(PdfOcrWorker.shouldPersistCandidate(header().text, emptyList(), candidate, "eng", embeddedNeedsOcr = true))
        assertFalse(PdfOcrWorker.shouldPersistCandidate(header().text, emptyList(), candidate, "eng"))
    }

    @Test fun legacySameTranscriptCanRepairGeometryWithoutInventingText() {
        val old = listOf(OcrWord("p", 0, "body", 30f, 40f, 90f, 50f, 90f))
        val candidate = listOf(OcrBox("body", 20, 250, 100, 270, 90f))
        assertFalse(PdfOcrWorker.shouldPersistCandidate("", old, candidate, "eng"))
        assertTrue(PdfOcrWorker.shouldPersistCandidate("", old, candidate, "eng", repairLegacyGeometry = true))
        assertFalse(PdfOcrWorker.shouldPersistCandidate("", old, listOf(OcrBox("different", 20, 250, 100, 270, 20f)), "eng", repairLegacyGeometry = true))
    }

    @Test fun storedPdfPointsAreComparedWithMappedCandidatePointsNotBitmapPixels() {
        val old = listOf(OcrWord("p", 0, "before", 10f, 20f, 50f, 40f, 40f))
        val pixelBoxes = listOf(OcrBox("after", 40, 80, 200, 160, 99f))
        val pageBoxes = listOf(OcrBox("after", 10, 20, 50, 40, 99f))
        assertFalse(PdfOcrWorker.shouldPersistCandidate("", old, pixelBoxes, "eng"))
        assertTrue(PdfOcrWorker.shouldPersistCandidate("", old, pixelBoxes, "eng", candidateInPageCoordinates = pageBoxes))
    }

    @Test fun canonicalMixedBodyCanBeSnappedByProductionHighlighterWordPolicy() {
        val embedded = header()
        val layer = preferOcrTextLayer(listOf(OcrWord("p", 0, "کتاب", 20f, 250f, 100f, 270f, 90f)), 842f) { embedded }
        val range = PdfWordSnap.wordRangeForPoints(layer, listOf(PdfUserPoint(60f, 260f)), java.util.Locale("ur"), 4f, 10f)
        assertNotNull(range)
        assertEquals("کتاب", layer.text.substring(range!!.start, range.end))
        assertEquals(listOf(PdfTextRect(20f, 250f, 100f, 270f)), layer.rectsForRange(range.start, range.end))
    }
}
