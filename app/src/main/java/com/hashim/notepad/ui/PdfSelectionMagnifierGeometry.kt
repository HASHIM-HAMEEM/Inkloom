package com.hashim.notepad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/** Preserve movement along the text line; only center the perpendicular axis for readable glyphs. */
internal fun selectionMagnifierSource(displayLinePx: Rect, pointer: Offset, rotation: Int): Offset =
    if (((rotation % 360 + 360) % 360) % 180 == 0) {
        Offset(pointer.x.coerceIn(displayLinePx.left, displayLinePx.right), displayLinePx.center.y)
    } else {
        Offset(displayLinePx.center.x, pointer.y.coerceIn(displayLinePx.top, displayLinePx.bottom))
    }
