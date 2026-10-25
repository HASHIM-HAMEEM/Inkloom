package com.hashim.notepad.ink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EraserBoundsPolicyTest {
    @Test
    fun rejects_only_segments_outside_expanded_stroke_bounds() {
        assertFalse(EraserBoundsPolicy.intersectsExpandedSegment(floatArrayOf(0f, 0f), floatArrayOf(4f, 0f), 1f, 10f, 10f, 20f, 20f))
        assertTrue(EraserBoundsPolicy.intersectsExpandedSegment(floatArrayOf(0f, 0f), floatArrayOf(4f, 0f), 1f, 4.5f, -1f, 8f, 1f))
        assertTrue(EraserBoundsPolicy.intersectsExpandedSegment(floatArrayOf(0f, 0f), floatArrayOf(4f, 0f), 1f, 4f, 1f, 8f, 3f))
    }
}
