package com.hashim.notepad.ui

import android.view.MotionEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.input.pointer.pointerInput
import com.hashim.notepad.pdf.PdfSelectionGesturePhase
import com.hashim.notepad.pdf.PdfSelectionGestureTracker
import com.hashim.notepad.pdf.PdfSelectionInputPolicy
import com.hashim.notepad.pdf.PdfSelectionPointerType

/** Observe the complete native stream without claiming it from scrolling or Compose selection. */
internal fun observePdfSelectionMotion(
    event: MotionEvent,
    tracker: PdfSelectionGestureTracker,
    onPointer: (PdfSelectionPointerType) -> Unit,
    onCanceled: () -> Unit,
): PdfSelectionGesturePhase {
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            val pointer = PdfSelectionInputPolicy.pointerType(event.getToolType(0))
            onPointer(pointer)
            tracker.down(pointer, event.x, event.y, event.eventTime)
        }
        MotionEvent.ACTION_MOVE -> tracker.advance(event.x, event.y, event.eventTime)
        MotionEvent.ACTION_UP -> tracker.up(event.eventTime)
        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
            tracker.cancel()
            onCanceled()
        }
    }
    return tracker.phase
}

@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.pdfSelectionMotionObserver(
    tracker: PdfSelectionGestureTracker,
    onPointer: (PdfSelectionPointerType) -> Unit,
    onPhase: (PdfSelectionGesturePhase) -> Unit,
    onCanceled: () -> Unit,
): Modifier = composed {
    val pointerCallback = rememberUpdatedState(onPointer)
    val phaseCallback = rememberUpdatedState(onPhase)
    val cancelCallback = rememberUpdatedState(onCanceled)
    Modifier.motionEventSpy { event ->
        phaseCallback.value(observePdfSelectionMotion(event, tracker, pointerCallback.value, cancelCallback.value))
    }.pointerInput(tracker) {
        // AndroidComposeView converts ACTION_CANCEL into pointer cancellation rather than
        // forwarding its MotionEvent to spies. A passive Final-pass watcher closes that gap.
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                } while (event.changes.any { it.pressed })
            } finally {
                if (!tracker.nativeReleaseObserved && !tracker.nativeCancellationObserved) {
                    phaseCallback.value(tracker.cancel())
                    cancelCallback.value()
                }
            }
        }
    }
}
