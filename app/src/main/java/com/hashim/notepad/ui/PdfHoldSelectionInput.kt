package com.hashim.notepad.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import com.hashim.notepad.pdf.PdfSelectionGestureTracker
import com.hashim.notepad.pdf.PdfSelectionInputPolicy
import kotlin.math.hypot

/**
 * Normal PDF reader input: a short press is a tap; an unconsumed hold starts selection and then
 * owns endpoint dragging. The native observer owns tracker state. This helper only reads it.
 */
internal fun Modifier.pdfHoldSelectionInput(
    tracker: PdfSelectionGestureTracker,
    holdTimeoutMs: Long? = null,
    touchSlopPx: Float? = null,
    onTap: (Offset) -> Unit,
    onHold: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onRelease: (Offset) -> Unit,
    onCanceled: () -> Unit,
    onPress: () -> Unit = {},
): Modifier = pointerInput(tracker, holdTimeoutMs, touchSlopPx) {
    awaitPdfHoldSelectionInput(
        tracker, holdTimeoutMs, touchSlopPx, onTap, onHold, onDrag, onRelease, onCanceled, onPress,
    )
}

internal suspend fun PointerInputScope.awaitPdfHoldSelectionInput(
    tracker: PdfSelectionGestureTracker,
    holdTimeoutMs: Long? = null,
    touchSlopPx: Float? = null,
    onTap: (Offset) -> Unit,
    onHold: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onRelease: (Offset) -> Unit,
    onCanceled: () -> Unit,
    onPress: () -> Unit = {},
) {
    val timeout = holdTimeoutMs ?: viewConfiguration.longPressTimeoutMillis
    val slop = touchSlopPx ?: viewConfiguration.touchSlop
    awaitEachGesture {
        var callbackCompleted = false
        var canceled = false
        try {
            val down = awaitFirstDown(requireUnconsumed = true)
            if (!PdfSelectionInputPolicy.acceptsHoldSelection(tracker.pointerType)) {
                callbackCompleted = true
                return@awaitEachGesture
            }
            // A new interaction supersedes a released gesture's still-loading text. Consumed
            // child-handle DOWN events never reach this hook, preserving their fresh drag token.
            onPress()
            val pointerId = down.id
            val downPosition = down.position
            var latestPoint = down.position
            var releasedBeforeHold = false

            // awaitEachGesture already supplies the restricted AwaitPointerEventScope. Its member
            // timeout keeps cancellation and event consumption in that same scope; do not nest an
            // outer PointerInputScope.awaitPointerEventScope or kotlinx coroutine timeout here.
            val finishedBeforeHold = withTimeoutOrNull<Boolean>(timeout) {
                var waiting = true
                while (waiting) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val change = event.changes.firstOrNull { it.id == pointerId }
                    if (tracker.nativeCancellationObserved || event.changes.count { it.pressed } >= 2 ||
                        change == null || change.isConsumed
                    ) {
                        canceled = true
                        waiting = false
                    } else {
                        latestPoint = change.position
                        if (hypot(
                                change.position.x - downPosition.x,
                                change.position.y - downPosition.y,
                            ) > slop
                        ) {
                            canceled = true
                            waiting = false
                        } else if (!change.pressed) {
                            releasedBeforeHold = true
                            waiting = false
                        }
                    }
                }
                true
            }

            if (canceled || tracker.nativeCancellationObserved) return@awaitEachGesture
            if (finishedBeforeHold != null) {
                if (releasedBeforeHold && tracker.nativeReleaseObserved &&
                    !tracker.nativeCancellationObserved
                ) {
                    onTap(latestPoint)
                    callbackCompleted = true
                }
                return@awaitEachGesture
            }

            onHold(latestPoint)
            do {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (tracker.nativeCancellationObserved || event.changes.count { it.pressed } >= 2) {
                    canceled = true
                    break
                }
                val change = event.changes.firstOrNull { it.id == pointerId }
                if (change == null) {
                    canceled = true
                    break
                }
                latestPoint = change.position
                if (change.position != change.previousPosition) onDrag(latestPoint)
                change.consume()
                if (!change.pressed) break
            } while (event.changes.any { it.pressed })

            if (!canceled && !tracker.nativeCancellationObserved && tracker.nativeReleaseObserved) {
                onRelease(latestPoint)
                callbackCompleted = true
            }
        } finally {
            // Invalidate async selection work after cancellation/disposal, but preserve normal
            // release so a cold text layer can still apply the user's latest endpoint afterwards.
            if (!callbackCompleted) onCanceled()
        }
    }
}
