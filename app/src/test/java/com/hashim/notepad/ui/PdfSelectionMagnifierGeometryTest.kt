package com.hashim.notepad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

class PdfSelectionMagnifierGeometryTest {
    @Test fun horizontalLensFollowsTheEndpointNotTheWholeLineCenter() {
        val line = Rect(20f, 40f, 280f, 60f)
        assertEquals(Offset(35f, 50f), selectionMagnifierSource(line, Offset(35f, 75f), 0))
        assertEquals(Offset(250f, 50f), selectionMagnifierSource(line, Offset(250f, 85f), 180))
    }
    @Test fun rotatedLensFollowsVerticalEndpointMotion() {
        val line = Rect(20f, 40f, 40f, 260f)
        assertEquals(Offset(30f, 55f), selectionMagnifierSource(line, Offset(10f, 55f), 90))
        assertEquals(Offset(30f, 230f), selectionMagnifierSource(line, Offset(50f, 230f), 270))
    }
    @Test fun sourcePointClampsOnlyAtLineEnds() {
        val line = Rect(20f, 40f, 280f, 60f)
        assertEquals(Offset(280f, 50f), selectionMagnifierSource(line, Offset(1000f, 75f), 0))
    }
}
