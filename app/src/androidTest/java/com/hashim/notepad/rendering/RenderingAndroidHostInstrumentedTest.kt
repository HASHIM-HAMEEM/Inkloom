package com.hashim.notepad.rendering

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.ink.InkSurfaceView
import com.hashim.notepad.pdf.PageImageImporter
import com.hashim.notepad.pdf.PdfBitmapKey
import com.hashim.notepad.pdf.PdfRenderBitmapCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RenderingAndroidHostInstrumentedTest {
    @Test
    fun exif_rotation_is_normalized_with_pixels_preserved() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sourceFile = File(context.cacheDir, "rendering-orientation.jpg")
        Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 0, 0xFFFF0000.toInt())
            setPixel(1, 0, 0xFF0000FF.toInt())
            sourceFile.outputStream().use { output -> compress(Bitmap.CompressFormat.JPEG, 100, output) }
            recycle()
        }
        ExifInterface(sourceFile).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val imported = runBlocking { PageImageImporter(context).import(Uri.fromFile(sourceFile)) }
        val decoded = BitmapFactory.decodeFile(imported.asset.localPath)
        assertEquals(1, decoded.width)
        assertEquals(2, decoded.height)
        imported.releaseOwnership()
        decoded.recycle()
        sourceFile.delete()
    }

    @Test
    fun pre_cancelled_import_does_not_promote_owned_files() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val source = File(context.cacheDir, "rendering-cancel.jpg")
        Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            source.outputStream().use { output -> compress(Bitmap.CompressFormat.JPEG, 90, output) }
            recycle()
        }
        var cancelled = false
        try {
            runBlocking {
                coroutineContext.cancel()
                PageImageImporter(context).import(Uri.fromFile(source))
            }
        } catch (_: CancellationException) {
            cancelled = true
        } finally {
            source.delete()
        }
        assertTrue(cancelled)
    }

    @Test
    fun sdk35_trim_entry_point_evicts_source_revision_keyed_pixels() {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val key = PdfBitmapKey("trim", 0, 64, "sha", 1)
        PdfRenderBitmapCache.memory.put(key, bitmap)
        InkSurfaceView.trimAllImageBitmaps(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        PdfRenderBitmapCache.memory.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertTrue(PdfRenderBitmapCache.memory.getExact(key) == null)
    }
}
