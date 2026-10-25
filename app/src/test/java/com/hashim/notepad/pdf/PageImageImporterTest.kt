package com.hashim.notepad.pdf

import android.graphics.Bitmap
import android.media.ExifInterface
import com.hashim.notepad.ink.ImageDecodeFence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PageImageImporterTest {
    @Test
    fun rotate90_normalizes_dimensions_and_preserves_both_pixels() {
        val source = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, 0xFFFF0000.toInt())
            setPixel(1, 0, 0xFF0000FF.toInt())
        }
        val normalized = PageImageImporter.normalizeOrientation(source, ExifInterface.ORIENTATION_ROTATE_90)
        assertEquals(1, normalized.width)
        assertEquals(2, normalized.height)
        val pixels = intArrayOf(normalized.getPixel(0, 0), normalized.getPixel(0, 1))
        assertTrue(0xFFFF0000.toInt() in pixels)
        assertTrue(0xFF0000FF.toInt() in pixels)
        normalized.recycle()
        source.recycle()
    }

    @Test
    fun normal_orientation_returns_original_bitmap_without_lossy_reencode() {
        val source = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
        assertTrue(PageImageImporter.normalizeOrientation(source, ExifInterface.ORIENTATION_NORMAL) === source)
        source.recycle()
    }

    @Test
    fun decode_fence_rejects_page_revision_and_generation_mismatches() {
        assertTrue(ImageDecodeFence.accepts("page", "page", "sha", "sha", 4L, 4L))
        assertTrue(!ImageDecodeFence.accepts("page", "other", "sha", "sha", 4L, 4L))
        assertTrue(!ImageDecodeFence.accepts("page", "page", "old", "new", 4L, 4L))
        assertTrue(!ImageDecodeFence.accepts("page", "page", "sha", "sha", 4L, 5L))
    }
}
