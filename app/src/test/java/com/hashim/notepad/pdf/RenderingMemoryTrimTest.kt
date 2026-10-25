package com.hashim.notepad.pdf

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class RenderingMemoryTrimTest {
    @Test
    fun critical_trim_evicts_decoded_pages_and_keeps_source_revision_contract() {
        val cache = PdfBitmapCache(maxBytes = 8 * 1024 * 1024)
        val old = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val key = PdfBitmapKey("asset", 0, 800, "sha", PDFIUM_RENDER_REVISION)
        try {
            old.setPixel(0, 0, 0xFF336699.toInt())
            cache.put(key, old)
            assertTrue(old.allocationByteCount > 0)
            assertEquals(old.allocationByteCount, old.byteCount)
            assertEquals(0xFF336699.toInt(), old.getPixel(0, 0))
            assertSame(old, cache.getExact(key))
            assertTrue(cache.sizeBytes() > 0)

            cache.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)

            assertNull(cache.getExact(key))
            assertEquals(0, cache.sizeBytes())
            // PdfBitmapCache drops its LruCache entry; it does not own/recycle caller bitmaps.
            assertFalse(old.isRecycled)
            assertNull(cache.getBest("asset", 0, 800, "sha", PDFIUM_RENDER_REVISION))
            assertNull(cache.getBest("asset", 0, 800, "different-sha", PDFIUM_RENDER_REVISION))
        } finally {
            cache.clear()
            if (!old.isRecycled) old.recycle()
        }
    }

    @Test
    fun running_low_trim_is_bounded_not_unbounded() {
        val cache = PdfBitmapCache(maxBytes = 8 * 1024 * 1024)
        val first = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val second = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val firstKey = PdfBitmapKey("asset", 0, 400, "sha", PDFIUM_RENDER_REVISION)
        val secondKey = PdfBitmapKey("asset", 1, 400, "sha", PDFIUM_RENDER_REVISION)
        try {
            first.setPixel(0, 0, 0xFFAA3300.toInt())
            second.setPixel(0, 0, 0xFF0033AA.toInt())
            cache.put(firstKey, first)
            cache.put(secondKey, second)
            val bytesBefore = cache.sizeBytes()
            assertTrue(bytesBefore > 0)
            assertEquals(first.allocationByteCount, first.byteCount)
            assertEquals(second.allocationByteCount, second.byteCount)

            cache.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)

            assertEquals(bytesBefore, cache.sizeBytes())
            assertSame(first, cache.getExact(firstKey))
            assertSame(second, cache.getExact(secondKey))
            assertSame(first, cache.getBest("asset", 0, 1, "sha", PDFIUM_RENDER_REVISION))
            assertSame(second, cache.getBest("asset", 1, 1, "sha", PDFIUM_RENDER_REVISION))
            assertEquals(0xFFAA3300.toInt(), first.getPixel(0, 0))
            assertEquals(0xFF0033AA.toInt(), second.getPixel(0, 0))
            assertNotNull(cache.getBestAtLeast("asset", 0, 400, "sha", PDFIUM_RENDER_REVISION))
        } finally {
            cache.clear()
            if (!first.isRecycled) first.recycle()
            if (!second.isRecycled) second.recycle()
        }
    }
}
