package com.hashim.notepad.pdf

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSelectionGesturePolicyTest {
    @Test
    fun shortFingerPressIsTapAndPreHoldMovementCancelsSelection() {
        val tap = PdfSelectionGestureTracker()
        tap.down(PdfSelectionPointerType.FINGER, 20f, 30f, 100L)
        assertEquals(PdfSelectionGesturePhase.TAP, tap.up(300L))

        val moved = PdfSelectionGestureTracker()
        moved.down(PdfSelectionPointerType.FINGER, 20f, 30f, 100L)
        assertEquals(PdfSelectionGesturePhase.CANCELED, moved.advance(40f, 30f, 200L))
        assertEquals(PdfSelectionGesturePhase.CANCELED, moved.up(250L))
    }

    @Test
    fun holdThenContinuousMovementBecomesEndpointDrag() {
        val gesture = PdfSelectionGestureTracker()
        gesture.down(PdfSelectionPointerType.FINGER, 20f, 30f, 100L)
        assertEquals(PdfSelectionGesturePhase.PRESSED, gesture.advance(20f, 30f, 549L))
        assertEquals(PdfSelectionGesturePhase.HELD, gesture.advance(20f, 30f, 550L))
        assertEquals(PdfSelectionGesturePhase.DRAGGING, gesture.advance(48f, 30f, 600L))
        assertEquals(PdfSelectionGesturePhase.COMPLETED, gesture.up(650L))
    }

    @Test
    fun cancelEndsAnySelectionGestureWithoutTurningIntoWriting() {
        val gesture = PdfSelectionGestureTracker()
        gesture.down(PdfSelectionPointerType.STYLUS, 20f, 30f, 100L)
        gesture.advance(20f, 30f, 600L)
        assertEquals(PdfSelectionGesturePhase.CANCELED, gesture.cancel())
        assertEquals(PdfSelectionGesturePhase.CANCELED, gesture.up(700L))
        assertFalse(
            PdfSelectionInputPolicy.entersWritingOnTap(
                PdfSelectionPointerType.STYLUS,
                gesture.phase,
                hasSelection = false,
            ),
        )
    }

    @Test
    fun directModeAcceptsFingerAndStylusButNotEraserOrUnknown() {
        assertTrue(PdfSelectionInputPolicy.acceptsDirectSelection(PdfSelectionPointerType.FINGER))
        assertTrue(PdfSelectionInputPolicy.acceptsDirectSelection(PdfSelectionPointerType.STYLUS))
        assertFalse(PdfSelectionInputPolicy.acceptsDirectSelection(PdfSelectionPointerType.ERASER))
        assertFalse(PdfSelectionInputPolicy.acceptsDirectSelection(PdfSelectionPointerType.UNKNOWN))
    }

    @Test
    fun fingerAndStylusSelectButStylusTapOnlyEntersWriting() {
        assertTrue(PdfSelectionInputPolicy.acceptsHoldSelection(PdfSelectionPointerType.FINGER))
        assertTrue(PdfSelectionInputPolicy.acceptsHoldSelection(PdfSelectionPointerType.STYLUS))
        assertTrue(PdfSelectionInputPolicy.acceptsHoldSelection(PdfSelectionPointerType.MOUSE))
        assertFalse(PdfSelectionInputPolicy.acceptsHoldSelection(PdfSelectionPointerType.ERASER))
        assertFalse(PdfSelectionInputPolicy.acceptsHoldSelection(PdfSelectionPointerType.UNKNOWN))

        assertTrue(
            PdfSelectionInputPolicy.entersWritingOnTap(
                PdfSelectionInputPolicy.pointerType(MotionEvent.TOOL_TYPE_STYLUS),
                PdfSelectionGesturePhase.TAP,
                hasSelection = false,
            ),
        )
        assertFalse(
            PdfSelectionInputPolicy.entersWritingOnTap(
                PdfSelectionPointerType.FINGER,
                PdfSelectionGesturePhase.TAP,
                hasSelection = false,
            ),
        )
        assertFalse(
            PdfSelectionInputPolicy.entersWritingOnTap(
                PdfSelectionPointerType.STYLUS,
                PdfSelectionGesturePhase.COMPLETED,
                hasSelection = false,
            ),
        )
        assertFalse(
            PdfSelectionInputPolicy.entersWritingOnTap(
                PdfSelectionPointerType.STYLUS,
                PdfSelectionGesturePhase.TAP,
                hasSelection = false,
                textHighlightingMode = true,
            ),
        )
    }

    @Test
    fun draggedSelectionRetainsFixedAnchorAndAnnotationQuadGeometry() {
        val layer = PdfGeometryTextLayer(
            text = "one two",
            characters = listOf(
                GeometryTextChar("one", 0, 3, PdfTextRect(0f, 0f, 30f, 10f), listOf(0), 0),
                GeometryTextChar(" ", 3, 4, PdfTextRect(31f, 0f, 35f, 10f), listOf(1), 0),
                GeometryTextChar("two", 4, 7, PdfTextRect(36f, 0f, 66f, 10f), listOf(2), 0),
            ),
        )
        val range = PdfWordSnap.rangeForHandle(
            anchorOffset = 7,
            targetOffset = 0,
            handle = PdfSelectionHandle.START,
        )
        assertEquals(TextSelectionRange(0, 7), range)
        val rects = layer.rectsForRange(requireNotNull(range).start, requireNotNull(range).end)
        assertEquals(rects, PdfWordSnap.topLeftRects(PdfWordSnap.quadPoints(rects, 100f), 100f))
        assertEquals("one two", layer.text.substring(requireNotNull(range).start, requireNotNull(range).end))
    }
}
