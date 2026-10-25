package com.hashim.notepad.ink

import kotlin.math.max
import kotlin.math.min

/** A false result is safe only when the exact stroke scan cannot intersect this expanded box. */
internal object EraserBoundsPolicy {
    fun intersectsExpandedSegment(
        a: FloatArray,
        b: FloatArray,
        radius: Float,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): Boolean {
        val minX = min(a[0], b[0]) - radius
        val maxX = max(a[0], b[0]) + radius
        val minY = min(a[1], b[1]) - radius
        val maxY = max(a[1], b[1]) + radius
        return maxX >= left && minX <= right && maxY >= top && minY <= bottom
    }
}
