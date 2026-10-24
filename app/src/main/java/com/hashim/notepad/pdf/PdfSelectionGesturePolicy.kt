package com.hashim.notepad.pdf

import android.view.MotionEvent
import kotlin.math.hypot

/** Input sources that the reader can distinguish without guessing from pixels. */
enum class PdfSelectionPointerType {
    FINGER,
    STYLUS,
    MOUSE,
    ERASER,
    UNKNOWN,
}

/**
 * Reader selection policy is deliberately separate from PDF rendering. In the default reader a
 * finger or stylus may select text after a hold; the explicit text-highlighting mode also allows
 * finger/stylus tap-and-drag selection without a hold. Eraser input is never reinterpreted as text
 * selection.
 */
internal object PdfSelectionInputPolicy {
    fun pointerType(toolType: Int): PdfSelectionPointerType = when (toolType) {
        MotionEvent.TOOL_TYPE_FINGER -> PdfSelectionPointerType.FINGER
        MotionEvent.TOOL_TYPE_STYLUS -> PdfSelectionPointerType.STYLUS
        MotionEvent.TOOL_TYPE_ERASER -> PdfSelectionPointerType.ERASER
        MotionEvent.TOOL_TYPE_MOUSE -> PdfSelectionPointerType.MOUSE
        else -> PdfSelectionPointerType.UNKNOWN
    }

    fun acceptsHoldSelection(pointerType: PdfSelectionPointerType): Boolean = when (pointerType) {
        PdfSelectionPointerType.FINGER,
        PdfSelectionPointerType.STYLUS,
        PdfSelectionPointerType.MOUSE,
        -> true
        PdfSelectionPointerType.ERASER,
        PdfSelectionPointerType.UNKNOWN,
        -> false
    }

    fun acceptsDirectSelection(pointerType: PdfSelectionPointerType): Boolean = when (pointerType) {
        PdfSelectionPointerType.FINGER,
        PdfSelectionPointerType.STYLUS,
        -> true
        PdfSelectionPointerType.MOUSE,
        PdfSelectionPointerType.ERASER,
        PdfSelectionPointerType.UNKNOWN,
        -> false
    }

    /** Keep the existing intentional stylus-tap shortcut, but never steal a hold, drag, or mode. */
    fun entersWritingOnTap(
        pointerType: PdfSelectionPointerType,
        gesture: PdfSelectionGesturePhase,
        hasSelection: Boolean,
        textHighlightingMode: Boolean = false,
    ): Boolean = pointerType == PdfSelectionPointerType.STYLUS &&
        gesture == PdfSelectionGesturePhase.TAP &&
        !textHighlightingMode &&
        !hasSelection
}

enum class PdfSelectionGesturePhase {
    IDLE,
    PRESSED,
    HELD,
    DRAGGING,
    TAP,
    COMPLETED,
    CANCELED,
}

/**
 * Small deterministic recognizer used by the reader policy and host tests. Movement before the
 * long-press deadline cancels text selection so a normal page scroll is not stolen. Once held,
 * movement becomes an endpoint drag. Coordinates are screen-local and only used for slop.
 */
internal class PdfSelectionGestureTracker(
    private val holdTimeoutMs: Long = DEFAULT_HOLD_TIMEOUT_MS,
    private val touchSlopPx: Float = DEFAULT_TOUCH_SLOP_PX,
) {
    var phase: PdfSelectionGesturePhase = PdfSelectionGesturePhase.IDLE
        private set
    var pointerType: PdfSelectionPointerType = PdfSelectionPointerType.UNKNOWN
        private set

    var nativeReleaseObserved: Boolean = false
        private set
    var nativeCancellationObserved: Boolean = false
        private set

    private var downX = 0f
    private var downY = 0f
    private var downAtMs = 0L

    fun down(pointerType: PdfSelectionPointerType, x: Float, y: Float, atMs: Long) {
        this.pointerType = pointerType
        downX = x
        downY = y
        downAtMs = atMs
        nativeReleaseObserved = false
        nativeCancellationObserved = false
        phase = if (PdfSelectionInputPolicy.acceptsHoldSelection(pointerType)) {
            PdfSelectionGesturePhase.PRESSED
        } else {
            PdfSelectionGesturePhase.CANCELED
        }
    }

    fun advance(x: Float, y: Float, atMs: Long): PdfSelectionGesturePhase {
        if (phase == PdfSelectionGesturePhase.PRESSED && atMs - downAtMs >= holdTimeoutMs) {
            phase = PdfSelectionGesturePhase.HELD
        }
        if (phase == PdfSelectionGesturePhase.PRESSED && movedBeyondSlop(x, y)) {
            phase = PdfSelectionGesturePhase.CANCELED
        } else if (phase == PdfSelectionGesturePhase.HELD && movedBeyondSlop(x, y)) {
            phase = PdfSelectionGesturePhase.DRAGGING
        }
        return phase
    }

    fun hold(atMs: Long): PdfSelectionGesturePhase {
        if (phase == PdfSelectionGesturePhase.PRESSED && atMs - downAtMs >= holdTimeoutMs) {
            phase = PdfSelectionGesturePhase.HELD
        }
        return phase
    }

    fun up(atMs: Long): PdfSelectionGesturePhase {
        nativeReleaseObserved = true
        phase = when (phase) {
            PdfSelectionGesturePhase.PRESSED -> {
                if (atMs - downAtMs >= holdTimeoutMs) PdfSelectionGesturePhase.COMPLETED
                else PdfSelectionGesturePhase.TAP
            }
            PdfSelectionGesturePhase.HELD,
            PdfSelectionGesturePhase.DRAGGING,
            -> PdfSelectionGesturePhase.COMPLETED
            else -> phase
        }
        return phase
    }

    fun cancel(): PdfSelectionGesturePhase {
        nativeCancellationObserved = true
        phase = PdfSelectionGesturePhase.CANCELED
        return phase
    }

    private fun movedBeyondSlop(x: Float, y: Float): Boolean =
        hypot(x - downX, y - downY) > touchSlopPx

    companion object {
        const val DEFAULT_HOLD_TIMEOUT_MS = 450L
        const val DEFAULT_TOUCH_SLOP_PX = 8f
    }
}
