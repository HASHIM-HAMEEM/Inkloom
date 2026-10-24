package com.hashim.notepad.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageEditGesturePolicyTest {
    @Test
    fun objectMode_routes_image_and_handle_contacts_without_ink_fallback() {
        assertEquals(
            ImageEditAction.MOVE,
            ImageEditGesturePolicy.downAction(true, ImageEditHit.IMAGE),
        )
        assertEquals(
            ImageEditAction.RESIZE,
            ImageEditGesturePolicy.downAction(true, ImageEditHit.RESIZE_HANDLE),
        )
        assertTrue(ImageEditGesturePolicy.consumesInk(true))
    }

    @Test
    fun drawing_mode_keeps_existing_ink_route_available() {
        assertEquals(
            ImageEditAction.IGNORE,
            ImageEditGesturePolicy.downAction(false, ImageEditHit.IMAGE),
        )
        assertTrue(!ImageEditGesturePolicy.consumesInk(false))
    }
}
