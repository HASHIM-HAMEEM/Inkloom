package com.hashim.notepad.ui

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSelectionHandleGeometryTest {
    @Test
    fun visualGlyphAndHitTargetStayStableInDpAcrossDensityAndAncestorZoom() {
        listOf(1f, 2f, 3f).forEach { density ->
            listOf(1f, 2f, 3f).forEach { zoom ->
                val metrics = pdfSelectionHandleMetrics(density, zoom)
                // The ancestor applies the zoom after this component draws.
                assertEquals(24f, metrics.visualDiameterPx * zoom / density, 0.001f)
                assertEquals(48f, metrics.hitDiameterPx * zoom / density, 0.001f)
                assertTrue(metrics.hitRadiusPx > metrics.visualRadiusPx)
            }
        }
    }

    @Test
    fun pathStemRotatesWithPageForNinetyAndTwoSeventyDegrees() {
        val anchor = Offset(100f, 100f)
        assertEquals(Offset(88f, 100f), selectionHandlePathPoint(anchor, 0f, 12f, 90))
        assertEquals(Offset(112f, 100f), selectionHandlePathPoint(anchor, 0f, 12f, 270))
        assertEquals(Offset(100f, 112f), selectionHandlePathPoint(anchor, 0f, 12f, 0))
        assertEquals(Offset(100f, 88f), selectionHandlePathPoint(anchor, 0f, 12f, 180))
        assertEquals(anchor, selectionHandlePathPoint(anchor, 0f, 0f, 0))
    }
}
