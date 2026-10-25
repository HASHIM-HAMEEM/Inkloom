package com.hashim.notepad.ui

import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.pdf.PdfSelectionGesturePhase
import com.hashim.notepad.pdf.PdfSelectionGestureTracker
import com.hashim.notepad.pdf.PdfSelectionInputPolicy
import com.hashim.notepad.pdf.PdfSelectionPointerType
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class PdfSelectionMotionObserverTest {
    @get:Rule val rule = createComposeRule()

    private fun motion(action: Int, at: Long, x: Float, tool: Int): MotionEvent {
        val properties = MotionEvent.PointerProperties().apply { id = 0; toolType = tool }
        val coords = MotionEvent.PointerCoords().apply { this.x = x; y = 60f; pressure = 1f; size = 1f }
        return MotionEvent.obtain(
            100L, at, action, 1, arrayOf(properties), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0,
            if (tool == MotionEvent.TOOL_TYPE_STYLUS) InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
    }

    @Test fun unconsumedNativeDownStillObservesMovedStylusAndReleaseWithoutWriting() {
        val tracker = PdfSelectionGestureTracker()
        var view: View? = null
        var pointer = PdfSelectionPointerType.UNKNOWN
        val phases = mutableListOf<PdfSelectionGesturePhase>()
        rule.setContent {
            view = LocalView.current
            Box(Modifier.fillMaxSize().pdfSelectionMotionObserver(
                tracker, { pointer = it }, { phases += it }, {},
            ))
        }
        listOf(
            motion(MotionEvent.ACTION_DOWN, 100L, 60f, MotionEvent.TOOL_TYPE_STYLUS),
            motion(MotionEvent.ACTION_MOVE, 200L, 100f, MotionEvent.TOOL_TYPE_STYLUS),
            motion(MotionEvent.ACTION_UP, 250L, 100f, MotionEvent.TOOL_TYPE_STYLUS),
        ).forEach { event ->
            try { rule.runOnIdle { view!!.dispatchTouchEvent(event) } } finally { event.recycle() }
        }
        rule.runOnIdle {
            assertEquals(PdfSelectionPointerType.STYLUS, pointer)
            assertEquals(3, phases.size)
            assertEquals(PdfSelectionGesturePhase.CANCELED, tracker.phase)
            assertFalse(PdfSelectionInputPolicy.entersWritingOnTap(pointer, tracker.phase, false))
        }
    }

    @Test fun nativeCancelInvalidatesPendingSelectionAndDoesNotBecomeATap() {
        val tracker = PdfSelectionGestureTracker()
        var view: View? = null
        var canceled = 0
        rule.setContent {
            view = LocalView.current
            Box(Modifier.fillMaxSize().pdfSelectionMotionObserver(
                tracker, {}, {}, { canceled++ },
            ))
        }
        listOf(
            motion(MotionEvent.ACTION_DOWN, 100L, 60f, MotionEvent.TOOL_TYPE_FINGER),
            motion(MotionEvent.ACTION_CANCEL, 200L, 60f, MotionEvent.TOOL_TYPE_FINGER),
        ).forEach { event ->
            try { rule.runOnIdle { view!!.dispatchTouchEvent(event) } } finally { event.recycle() }
        }
        rule.runOnIdle {
            assertEquals(1, canceled)
            assertEquals(PdfSelectionGesturePhase.CANCELED, tracker.phase)
        }
    }

    @Test fun fingerAndStylusNativeCancelNeverInvokesTapPolicy() {
        listOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_STYLUS).forEach { tool ->
            val tracker = PdfSelectionGestureTracker()
            var tapAttempts = 0
            fun observe(event: MotionEvent) {
                try {
                    val phase = observePdfSelectionMotion(event, tracker, {}, {})
                    if (phase == PdfSelectionGesturePhase.TAP) tapAttempts++
                } finally {
                    event.recycle()
                }
            }

            observe(motion(MotionEvent.ACTION_DOWN, 100L, 60f, tool))
            observe(motion(MotionEvent.ACTION_CANCEL, 200L, 60f, tool))

            assertEquals(PdfSelectionGesturePhase.CANCELED, tracker.phase)
            assertEquals(0, tapAttempts)
            assertFalse(
                PdfSelectionInputPolicy.entersWritingOnTap(
                    tracker.pointerType,
                    tracker.phase,
                    hasSelection = false,
                ),
            )
        }
    }

    @Test fun nativeSecondPointerCancelsWithoutReleaseOrTap() {
        val tracker = PdfSelectionGestureTracker()
        var canceled = 0
        val down = motion(MotionEvent.ACTION_DOWN, 100L, 60f, MotionEvent.TOOL_TYPE_FINGER)
        val pointerDown = motion(
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            200L,
            64f,
            MotionEvent.TOOL_TYPE_FINGER,
        )
        try {
            observePdfSelectionMotion(down, tracker, {}, { canceled++ })
            observePdfSelectionMotion(pointerDown, tracker, {}, { canceled++ })
        } finally {
            down.recycle()
            pointerDown.recycle()
        }

        assertEquals(1, canceled)
        assertEquals(PdfSelectionGesturePhase.CANCELED, tracker.phase)
        assertFalse(tracker.nativeReleaseObserved)
    }
}
