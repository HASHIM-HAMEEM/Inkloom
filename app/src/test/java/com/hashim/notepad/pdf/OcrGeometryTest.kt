package com.hashim.notepad.pdf

import com.hashim.notepad.data.OcrWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class OcrGeometryTest {
    @Test
    fun detectsPagesWithFewerThanTwentyExtractableCharacters() {
        assertTrue(OcrGeometry.isScannedPage("1234567890123456789"))
        assertFalse(OcrGeometry.isScannedPage("12345678901234567890"))
        assertTrue(OcrGeometry.isScannedPage("  \n\t"))
    }

    @Test
    fun mapsBitmapWordBoxesIntoPdfPointCoordinates() {
        assertEquals(
            PdfTextRect(100f, 50f, 200f, 100f),
            OcrGeometry.bitmapRectToPdf(200, 100, 400, 200, 1000, 2000, 500f, 1000f),
        )
    }

    @Test
    fun ocrTextLayerSupportsMultiWordSearchAndCharacterGeometry() {
        val layer = OcrGeometry.toTextLayer(
            listOf(
                OcrWord("page", 1, "survives", 50f, 20f, 110f, 34f, 92f),
                OcrWord("page", 0, "text", 10f, 20f, 42f, 34f, 95f),
            ),
        )
        assertEquals("text survives", layer.text)
        assertEquals(1, findPdfTextHits("page", 0, layer, "text survives").size)
        assertEquals(2, layer.rectsForRange(0, layer.text.length).size)
        assertTrue(layer.characters.all { it.box.right > it.box.left })
    }

    @Test
    fun ocrWordSearchFoldsArabicAndMatchesInsideAndAcrossWords() {
        val words = listOf(
            OcrWord("page", 0, "لُغَةٌ", 10f, 20f, 50f, 34f, 98f),
            OcrWord("page", 1, "عَرَبِيَّةٌ", 55f, 20f, 120f, 34f, 98f),
        )
        val layer = OcrGeometry.toTextLayer(words)
        val language = findOcrWordHits("page", 0, words, "لغة").single()
        val arabic = findOcrWordHits("page", 0, words, "عربية").single()
        val adjacentWords = findOcrWordHits("page", 0, words, "لغة عربية").single()

        assertEquals("لُغَةٌ", layer.text.substring(language.matchStart, language.matchEnd))
        assertEquals("عَرَبِيَّةٌ", layer.text.substring(arabic.matchStart, arabic.matchEnd))
        assertEquals("لُغَةٌ عَرَبِيَّةٌ", layer.text.substring(adjacentWords.matchStart, adjacentWords.matchEnd))
        assertEquals(1, findOcrWordHits("page", 0, words, "لغـه").size)
        assertEquals(1, findOcrWordHits("page", 0, words, "عَرَبِیَّة").size)

        val characterIndex = requireNotNull(PdfWordSnap.nearestCharacterIndex(layer, 30f, 27f, 0f, 0f))
        val selectedRange = requireNotNull(
            PdfWordSnap.wordRange(layer.text, characterIndex, Locale.forLanguageTag("ar")),
        )
        assertEquals("لُغَةٌ", layer.text.substring(selectedRange.start, selectedRange.end))
    }

    @Test
    fun ocrSearchIgnoresInternalBidiControlAndMapsTheHitToOriginalText() {
        val source = "لـ\u200Eغة"
        val words = listOf(OcrWord("page", 0, source, 10f, 20f, 50f, 34f, 98f))

        val hit = findOcrWordHits("page", 0, words, "لغة").single()

        assertEquals(0, hit.matchStart)
        assertEquals(source.length, hit.matchEnd)
        assertEquals(source, hit.snippet.substring(hit.snippetMatchStart, hit.snippetMatchEnd))
    }

    @Test
    fun ocrGeometryOverridesNonEmptyEmbeddedTextForSelection() {
        val ocrWord = OcrWord("page", 0, "لُغَةٌ", 10f, 20f, 50f, 34f, 98f)
        var embeddedTextLoaded = false

        val selectedText = preferOcrTextLayer(listOf(ocrWord)) {
            embeddedTextLoaded = true
            PdfGeometryText.order("unrelated embedded text", emptyList())
        }

        assertTrue(embeddedTextLoaded)
        assertEquals("لُغَةٌ", selectedText.text)
        assertEquals(10f, selectedText.characters.first().box.left, 0f)
    }

    @Test
    fun usableEmbeddedGeometryWinsOverStaleCachedOcr() {
        val ocrWord = OcrWord("page", 0, "weak cached OCR", 10f, 20f, 50f, 34f, 30f)
        val source = "A substantial embedded text layer remains usable"
        val embedded = PdfGeometryText.order(
            source,
            source.mapIndexed { index, _ -> PdfTextRect(index.toFloat(), 0f, index + 1f, 10f) },
        )

        val selected = preferOcrTextLayer(listOf(ocrWord)) { embedded }

        assertEquals(source, selected.text)
        assertEquals(embedded.characters, selected.characters)
    }

    @Test
    fun brokenOrFailedEmbeddedLayerFallsBackToCachedOcr() {
        val ocrWord = OcrWord("page", 0, "cached OCR", 10f, 20f, 50f, 34f, 30f)
        val broken = PdfGeometryTextLayer(
            "A substantial but geometrically broken embedded text layer",
            listOf(GeometryTextChar("A", 0, 1, PdfTextRect(0f, 0f, 0f, 0f), emptyList(), 0)),
        )

        assertEquals("cached OCR", preferOcrTextLayer(listOf(ocrWord)) { broken }.text)
        assertEquals("cached OCR", preferOcrTextLayer(listOf(ocrWord)) { error("embedded loader failed") }.text)
    }

    @Test
    fun bitmapBoxesClampToPdfBoundsWithoutChangingCoordinateOrder() {
        assertEquals(
            PdfTextRect(0f, 0f, 100f, 200f),
            OcrGeometry.bitmapRectToPdf(-10, 500, 200, -20, 100, 100, 100f, 200f),
        )
    }

    @Test
    fun productionMapperInverseMapsAllCornersAndRetainsQuad() {
        val padded = OcrPreprocess.deskewTransform(320, 180, 2.5f)
        val originalWord = OcrFloatRect(12f, 24f, 176f, 51f)
        val processed = padded.originalToProcessed.mapRect(
            originalWord.left,
            originalWord.top,
            originalWord.right,
            originalWord.bottom,
        )
        val raw = OcrBox(
            "word",
            processed.rect.left.toInt(),
            processed.rect.top.toInt(),
            processed.rect.right.toInt(),
            processed.rect.bottom.toInt(),
            88f,
        )

        val mapped = OcrGeometry.processedBoxToOriginal(
            raw,
            padded.processedToOriginal,
            originalWidth = 320,
            originalHeight = 180,
        )

        assertTrue(mapped.left <= originalWord.left)
        assertTrue(mapped.top <= originalWord.top)
        assertTrue(mapped.right >= originalWord.right)
        assertTrue(mapped.bottom >= originalWord.bottom)
        val quad = requireNotNull(mapped.quad)
        assertEquals(4, listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft).size)
        assertTrue(listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft).all {
            it.x in 0f..320f && it.y in 0f..180f
        })
    }

    @Test
    fun textLayerOffsetsUseUtf16EdgesWithoutSplittingSupplementaryCharacters() {
        val layer = OcrGeometry.toTextLayer(
            listOf(OcrWord("page", 0, "A😀ب", 10f, 20f, 80f, 34f, 91f)),
        )
        assertEquals("A😀ب", layer.text)
        assertEquals(0, layer.characters[0].start)
        assertEquals(1, layer.characters[0].end)
        assertEquals("😀", layer.characters[1].text)
        assertEquals(1, layer.characters[1].start)
        assertEquals(3, layer.characters[1].end)
        assertEquals("ب", layer.characters[2].text)
        assertEquals(3, layer.characters[2].start)
        assertEquals(4, layer.characters[2].end)
        assertTrue(layer.characters.all { it.start < it.end })
    }
}
