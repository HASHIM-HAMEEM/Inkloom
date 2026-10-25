package com.hashim.notepad.ui

import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.pdf.PdfSelectionGesturePhase
import com.hashim.notepad.pdf.PdfSelectionGestureTracker
import com.hashim.notepad.pdf.PdfSelectionLoadToken
import com.hashim.notepad.pdf.PdfSelectionPointerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class PdfHoldSelectionInputTest {
    @get:Rule val rule = createComposeRule()

    private data class Callbacks(
        val taps: MutableList<Offset> = mutableListOf(),
        val holds: MutableList<Offset> = mutableListOf(),
        val drags: MutableList<Offset> = mutableListOf(),
        val releases: MutableList<Offset> = mutableListOf(),
        var canceled: Int = 0,
    )

    private fun setInput(
        tracker: PdfSelectionGestureTracker = PdfSelectionGestureTracker(holdTimeoutMs = 100L, touchSlopPx = 8f),
        callbacks: Callbacks = Callbacks(),
        extra: Modifier = Modifier,
        onNativePointer: (PdfSelectionPointerType) -> Unit = {},
        onNativePhase: (PdfSelectionGesturePhase) -> Unit = {},
        onNativeCanceled: () -> Unit = {},
    ): Pair<PdfSelectionGestureTracker, Callbacks> {
        rule.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(extra)
                    .pdfHoldSelectionInput(
                        tracker = tracker,
                        holdTimeoutMs = 100L,
                        touchSlopPx = 8f,
                        onTap = { callbacks.taps += it },
                        onHold = { callbacks.holds += it },
                        onDrag = { callbacks.drags += it },
                        onRelease = { callbacks.releases += it },
                        onCanceled = { callbacks.canceled++ },
                    )
                    .pdfSelectionMotionObserver(
                        tracker = tracker,
                        onPointer = onNativePointer,
                        onPhase = onNativePhase,
                        onCanceled = onNativeCanceled,
                    )
                    .testTag("pdf-input"),
            )
        }
        return tracker to callbacks
    }

    @Test
    fun normalTapFiresExactlyOnceAfterNativeRelease() {
        val (_, callbacks) = setInput()
        rule.onNodeWithTag("pdf-input").performTouchInput {
            down(center)
            advanceEventTime(20L)
            up()
        }
        rule.waitForIdle()

        assertEquals(1, callbacks.taps.size)
        assertTrue(callbacks.holds.isEmpty())
        assertTrue(callbacks.releases.isEmpty())
        assertEquals(0, callbacks.canceled)
    }

    @Test
    fun stylusNativeCancelNeverFiresTap() {
        val tracker = PdfSelectionGestureTracker(holdTimeoutMs = 100L, touchSlopPx = 8f)
        val callbacks = Callbacks()
        var view: View? = null
        rule.setContent {
            view = LocalView.current
            Box(
                Modifier
                    .fillMaxSize()
                    .pdfHoldSelectionInput(
                        tracker = tracker,
                        holdTimeoutMs = 100L,
                        touchSlopPx = 8f,
                        onTap = { callbacks.taps += it },
                        onHold = { callbacks.holds += it },
                        onDrag = { callbacks.drags += it },
                        onRelease = { callbacks.releases += it },
                        onCanceled = { callbacks.canceled++ },
                    )
                    .pdfSelectionMotionObserver(tracker, {}, {}, {})
                    .testTag("pdf-input"),
            )
        }
        dispatchNative(view!!, nativeMotion(MotionEvent.ACTION_DOWN, 100L, 60f, MotionEvent.TOOL_TYPE_STYLUS))
        dispatchNative(view!!, nativeMotion(MotionEvent.ACTION_CANCEL, 120L, 60f, MotionEvent.TOOL_TYPE_STYLUS))
        rule.waitForIdle()

        assertEquals(PdfSelectionPointerType.STYLUS, tracker.pointerType)
        assertEquals(0, callbacks.taps.size)
        assertTrue(callbacks.canceled >= 1)
        assertFalse(tracker.nativeReleaseObserved)
        assertTrue(tracker.nativeCancellationObserved)
    }

    @Test
    fun twoFingerDownCancelsWithoutTapOrRelease() {
        val trackerAndCallbacks = setInput()
        val tracker = trackerAndCallbacks.first
        val callbacks = trackerAndCallbacks.second
        rule.onNodeWithTag("pdf-input").performTouchInput {
            down(Offset(40f, 40f))
            advanceEventTime(20L)
            down(pointerId = 1, position = Offset(120f, 40f))
            advanceEventTime(20L)
            up(pointerId = 1)
            up(pointerId = 0)
        }
        rule.waitForIdle()

        assertTrue(callbacks.taps.isEmpty())
        assertTrue(callbacks.releases.isEmpty())
        assertTrue(callbacks.canceled >= 1)
        assertTrue(tracker.nativeCancellationObserved)
        assertEquals(PdfSelectionGesturePhase.CANCELED, tracker.phase)
    }

    @Test
    fun preHoldMovementIsNotConsumedBySelectionInput() {
        var parentConsumedMoves = 0
        val parent = Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    event.changes.firstOrNull { it.position != it.previousPosition }?.let {
                        it.consume()
                        parentConsumedMoves++
                    }
                } while (event.changes.any { it.pressed })
            }
        }
        val (_, callbacks) = setInput(extra = parent)
        rule.onNodeWithTag("pdf-input").performTouchInput {
            down(Offset(40f, 40f))
            advanceEventTime(20L)
            moveBy(Offset(40f, 0f))
            up()
        }
        rule.waitForIdle()

        assertTrue(parentConsumedMoves >= 1)
        assertTrue(callbacks.taps.isEmpty())
        assertTrue(callbacks.holds.isEmpty())
        assertTrue(callbacks.drags.isEmpty())
        assertTrue(callbacks.releases.isEmpty())
    }

    @Test
    fun holdThenContinuousDragReleaseReportsLatestEndpoint() {
        val (_, callbacks) = setInput()
        val start = Offset(40f, 40f)
        val end = Offset(150f, 80f)
        rule.onNodeWithTag("pdf-input").performTouchInput { down(start) }
        rule.mainClock.advanceTimeBy(120L)
        rule.onNodeWithTag("pdf-input").performTouchInput {
            moveTo(end)
            up()
        }
        rule.waitForIdle()

        assertEquals(1, callbacks.holds.size)
        assertTrue(callbacks.drags.isNotEmpty())
        assertEquals(end, callbacks.drags.last())
        assertEquals(listOf(end), callbacks.releases)
        assertTrue(callbacks.taps.isEmpty())
    }

    @Test
    fun cancellationInvalidatesHeldRequestAndCannotReleaseIt() {
        var requestGeneration = 0
        var activeRequest: Int? = null
        val tracker = PdfSelectionGestureTracker(holdTimeoutMs = 100L, touchSlopPx = 8f)
        val callbacks = Callbacks()
        rule.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .pdfHoldSelectionInput(
                        tracker = tracker,
                        holdTimeoutMs = 100L,
                        touchSlopPx = 8f,
                        onTap = { callbacks.taps += it },
                        onHold = {
                            requestGeneration += 1
                            activeRequest = requestGeneration
                            callbacks.holds += it
                        },
                        onDrag = { callbacks.drags += it },
                        onRelease = { callbacks.releases += it },
                        onCanceled = {
                            activeRequest = null
                            callbacks.canceled++
                        },
                    )
                    .pdfSelectionMotionObserver(tracker, {}, {}, {})
                    .testTag("pdf-input"),
            )
        }
        rule.onNodeWithTag("pdf-input").performTouchInput { down(Offset(40f, 40f)) }
        rule.mainClock.advanceTimeBy(120L)
        rule.onNodeWithTag("pdf-input").performTouchInput { cancel() }
        rule.waitForIdle()

        assertEquals(1, callbacks.holds.size)
        assertTrue(callbacks.canceled >= 1)
        assertEquals(null, activeRequest)
        assertTrue(callbacks.releases.isEmpty())
        assertTrue(callbacks.taps.isEmpty())
    }

    @Test
    fun childHandleConsumedDownDoesNotCancelOrStealItsSelectionGesture() {
        val tracker = PdfSelectionGestureTracker(holdTimeoutMs = 100L, touchSlopPx = 8f)
        val callbacks = Callbacks()
        var handleMoves = 0
        rule.setContent {
            Box(
                Modifier.fillMaxSize().pdfHoldSelectionInput(
                    tracker, holdTimeoutMs = 100L, touchSlopPx = 8f,
                    onTap = { callbacks.taps += it }, onHold = { callbacks.holds += it },
                    onDrag = { callbacks.drags += it }, onRelease = { callbacks.releases += it },
                    onCanceled = { callbacks.canceled++ },
                ).pdfSelectionMotionObserver(tracker, {}, {}, {}),
            ) {
                // The production PDF handles likewise consume DOWN before the page detector.
                Box(Modifier.size(96.dp).testTag("selection-handle").pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { change ->
                                if (change.position != change.previousPosition) handleMoves++
                                change.consume()
                            }
                        } while (event.changes.any { it.pressed })
                    }
                })
            }
        }
        rule.onNodeWithTag("selection-handle").performTouchInput {
            down(Offset(30f, 30f))
            advanceEventTime(20L)
            moveBy(Offset(20f, 0f))
            up()
        }
        rule.waitForIdle()
        assertTrue(handleMoves > 0)
        assertTrue(callbacks.taps.isEmpty())
        assertTrue(callbacks.holds.isEmpty())
        assertTrue(callbacks.drags.isEmpty())
        assertEquals(0, callbacks.canceled)
    }

    @Test
    fun newTapRejectsAReleasedHoldsLateTextResult() {
        val tracker = PdfSelectionGestureTracker(holdTimeoutMs = 100L, touchSlopPx = 8f)
        val token = PdfSelectionLoadToken()
        var pendingRequest = 0L
        var taps = 0
        var released = false
        var selectionApplied = false
        rule.setContent {
            Box(Modifier.fillMaxSize().pdfHoldSelectionInput(
                tracker, holdTimeoutMs = 100L, touchSlopPx = 8f,
                onPress = { token.invalidate() },
                onTap = { taps++ },
                onHold = { pendingRequest = token.begin() },
                onDrag = {},
                onRelease = { released = true },
                onCanceled = { token.invalidate() },
            ).pdfSelectionMotionObserver(tracker, {}, {}, {}).testTag("cold-selection-page"))
        }
        rule.onNodeWithTag("cold-selection-page").performTouchInput { down(Offset(40f, 40f)) }
        rule.mainClock.advanceTimeBy(120L)
        rule.onNodeWithTag("cold-selection-page").performTouchInput { up() }
        rule.waitForIdle()
        assertTrue(released)
        assertTrue("Normal release must still allow its pending text layer", token.isCurrent(pendingRequest))

        rule.onNodeWithTag("cold-selection-page").performTouchInput {
            down(Offset(120f, 40f))
            advanceEventTime(20L)
            up()
        }
        rule.waitForIdle()
        assertEquals(1, taps)
        // Simulate the old load's completion after the later tap, using the production token gate.
        if (token.isCurrent(pendingRequest)) selectionApplied = true
        assertFalse("A later tap must reject the released hold's stale text", selectionApplied)
    }

    private fun dispatchNative(view: View, event: MotionEvent) {
        try {
            rule.runOnIdle { view.dispatchTouchEvent(event) }
        } finally {
            event.recycle()
        }
    }

    private fun nativeMotion(action: Int, at: Long, x: Float, tool: Int): MotionEvent {
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = tool
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            y = 60f
            pressure = 1f
            size = 1f
        }
        return MotionEvent.obtain(
            0L,
            at,
            action,
            1,
            arrayOf(properties),
            arrayOf(coords),
            0,
            0,
            1f,
            1f,
            0,
            0,
            if (tool == MotionEvent.TOOL_TYPE_STYLUS) InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
    }
}
