package com.hashim.notepad.pdf

import com.hashim.notepad.data.OcrWord
import com.hashim.notepad.data.PdfMark
import com.hashim.notepad.data.PdfMarkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class PdfSelectionGeometryTest {
    @Test
    fun nativeBoundaryHitIsLineAwareAndNeverSplitsSurrogateCluster() {
        val layer = PdfGeometryTextLayer(
            text = "a\uD83D\uDE00b\nc",
            characters = listOf(
                GeometryTextChar("a", 0, 1, PdfTextRect(0f, 0f, 8f, 10f), listOf(0), 0),
                GeometryTextChar("\uD83D\uDE00", 1, 3, PdfTextRect(10f, 0f, 24f, 10f), listOf(1), 0),
                GeometryTextChar("b", 3, 4, PdfTextRect(26f, 0f, 34f, 10f), listOf(2), 0),
                GeometryTextChar("c", 5, 6, PdfTextRect(0f, 30f, 8f, 40f), listOf(3), 1),
            ),
        )

        val emojiBoundary = requireNotNull(layer.nearestBoundaryOffset(17f, 5f, 4f))
        assertTrue(emojiBoundary == 1 || emojiBoundary == 3)
        assertFalse(emojiBoundary == 2)
        assertEquals(5, layer.nearestBoundaryOffset(4f, 35f, 4f))
        assertEquals(null, layer.nearestBoundaryOffset(4f, 20f, 4f))
    }

    @Test
    fun nativeBoundaryHitNeverSplitsArabicCombiningCluster() {
        val layer = PdfGeometryTextLayer(
            text = "لُب",
            characters = listOf(
                GeometryTextChar("لُ", 0, 2, PdfTextRect(0f, 0f, 18f, 12f), listOf(0, 1), 0),
                GeometryTextChar("ب", 2, 3, PdfTextRect(20f, 0f, 30f, 12f), listOf(2), 0),
            ),
        )

        val boundary = requireNotNull(layer.nearestBoundaryOffset(17f, 6f, 2f))
        assertTrue(boundary == 0 || boundary == 2)
        assertFalse(boundary == 1)
    }

    @Test
    fun rectsForRangeKeepsDisjointColumnsSeparate() {
        val layer = PdfGeometryTextLayer(
            text = "abCD",
            characters = listOf(
                GeometryTextChar("a", 0, 1, PdfTextRect(0f, 0f, 8f, 10f), listOf(0), 0),
                GeometryTextChar("b", 1, 2, PdfTextRect(9f, 0f, 17f, 10f), listOf(1), 0),
                GeometryTextChar("C", 2, 3, PdfTextRect(100f, 0f, 108f, 10f), listOf(2), 0),
                GeometryTextChar("D", 3, 4, PdfTextRect(109f, 0f, 117f, 10f), listOf(3), 0),
            ),
        )

        assertEquals(
            listOf(
                PdfTextRect(0f, 0f, 17f, 10f),
                PdfTextRect(100f, 0f, 117f, 10f),
            ),
            layer.rectsForRange(0, 4),
        )
    }

    @Test
    fun rtlEndpointsUseTheClusterVisualEdgesIndependently() {
        val layer = PdfGeometryTextLayer(
            text = "بج",
            characters = listOf(
                GeometryTextChar("ب", 0, 1, PdfTextRect(80f, 0f, 100f, 12f), listOf(0), 0),
                GeometryTextChar("ج", 1, 2, PdfTextRect(58f, 0f, 76f, 12f), listOf(1), 0),
            ),
        )

        assertEquals(100f, requireNotNull(layer.boundaryForOffset(0, start = true)).x, 0f)
        assertEquals(58f, requireNotNull(layer.boundaryForOffset(2, start = false)).x, 0f)
        assertTrue(requireNotNull(layer.boundaryForOffset(0, start = true)).isRtl)
    }

    @Test
    fun mixedDirectionEndpointsStayOnEachClusterVisualEdge() {
        val layer = PdfGeometryTextLayer(
            text = "aب",
            characters = listOf(
                GeometryTextChar("a", 0, 1, PdfTextRect(100f, 0f, 110f, 12f), listOf(0), 0),
                GeometryTextChar("ب", 1, 2, PdfTextRect(70f, 0f, 90f, 12f), listOf(1), 0),
            ),
        )

        assertEquals(100f, requireNotNull(layer.boundaryForOffset(0, start = true)).x, 0f)
        assertEquals(70f, requireNotNull(layer.boundaryForOffset(2, start = false)).x, 0f)
        assertTrue(requireNotNull(layer.boundaryForOffset(2, start = false)).isRtl)
    }

    @Test
    fun crossingKeepsTheOppositeEndpointFixed() {
        val startHandle = PdfSelectionHandle.START
        assertEquals(
            TextSelectionRange(8, 12),
            PdfWordSnap.rangeForHandle(8, 12, startHandle),
        )
        assertEquals(
            TextSelectionRange(3, 8),
            PdfWordSnap.rangeForHandle(8, 3, startHandle),
        )
        assertEquals(
            TextSelectionRange(3, 10),
            PdfWordSnap.rangeForHandle(3, 10, PdfSelectionHandle.END),
        )
        assertEquals(
            TextSelectionRange(1, 3),
            PdfWordSnap.rangeForHandle(3, 1, PdfSelectionHandle.END),
        )
    }

    @Test
    fun ocrHandleMovementRemainsWordLevelAndDoesNotInventGlyphBoundaries() {
        val layer = OcrGeometry.toTextLayer(
            listOf(
                OcrWord("page", 0, "لغة", 10f, 20f, 50f, 34f, 98f),
                OcrWord("page", 1, "عربية", 55f, 20f, 120f, 34f, 98f),
            ),
        )

        assertEquals(
            TextSelectionRange(0, 3),
            PdfWordSnap.ocrWordBoundary(
                layer = layer,
                x = 30f,
                y = 27f,
                toleranceX = 0f,
                toleranceY = 0f,
                handle = PdfSelectionHandle.END,
                anchorOffset = 0,
                locale = Locale.forLanguageTag("ar"),
            ),
        )
    }

    @Test
    fun savedHighlightAndUnderlineQuadsRoundTripToTopLeftRects() {
        val rects = listOf(
            PdfTextRect(10f, 20f, 40f, 32f),
            PdfTextRect(100f, 50f, 125f, 62f),
        )
        listOf(PdfMarkKind.HIGHLIGHT, PdfMarkKind.UNDERLINE).forEach { kind ->
            val mark = PdfMark(
                id = kind.db,
                notebookId = "notebook",
                pageId = "page",
                kind = kind,
                colorArgb = 0x66FFFF00,
                quads = PdfWordSnap.quadPoints(rects, 200f),
                charStart = 0,
                charEnd = 4,
                text = "text",
                note = null,
                createdAt = 1L,
                updatedAt = 1L,
            )
            assertEquals(rects, PdfWordSnap.topLeftRects(mark.quads, 200f))
        }
    }
}
