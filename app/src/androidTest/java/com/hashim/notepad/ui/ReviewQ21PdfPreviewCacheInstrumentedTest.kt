package com.hashim.notepad.ui

import android.content.ContentValues
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.pdf.PDFIUM_RENDER_REVISION
import com.hashim.notepad.pdf.PdfRenderBitmapCache
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Native-device regression for the production PagePreview loader. It uses the real repository,
 * SQLite asset row, PDFium renderer, memory cache, and persistent WebP path; no copied renderer
 * or fake bitmap producer stands in for production wiring.
 */
@RunWith(AndroidJUnit4::class)
class ReviewQ21PdfPreviewCacheInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var repo: NotePadRepository
    private lateinit var databaseName: String
    private val files = ArrayList<File>()

    @Before
    fun setUp() {
        databaseName = "review-q21-preview-${UUID.randomUUID()}.db"
        repo = NotePadRepository(context, databaseName)
        PdfRenderBitmapCache.memory.clear()
    }

    @After
    fun tearDown() {
        PdfRenderBitmapCache.memory.clear()
        repo.helper.close()
        context.deleteDatabase(databaseName)
        files.forEach { it.delete() }
    }

    @Test
    fun sameIdChangedShaCannotReuseWarmPixelsAndSurvivesDiskRestart() = runBlocking {
        val assetId = "q21-${UUID.randomUUID()}"
        val oldFile = copyAsset("n03-stored-import.pdf", "$assetId-old.pdf")
        val newFile = copyAsset("scanned-english.pdf", "$assetId-new.pdf")
        val oldSha = sha256(oldFile)
        val newSha = sha256(newFile)
        insertAsset(assetId, oldFile, oldSha)

        val oldBitmap = loadPdfPageBitmap(context, repo, assetId, pageIndex = 0, renderWidth = 640)
        assertNotNull("the real PDFium path must render the old source", oldBitmap)
        val oldPixels = sampledDigest(oldBitmap!!)
        val oldPreview = previewFile(context, assetId, 0, 640, oldSha, PDFIUM_RENDER_REVISION)
        awaitFile(oldPreview)

        // Same asset ID, different immutable path and SHA. Leave the old bitmap warm deliberately.
        updateAsset(assetId, newFile, newSha)
        val freshBitmap = loadPdfPageBitmap(context, repo, assetId, pageIndex = 0, renderWidth = 640)
        assertNotNull("the changed source must render through the production loader", freshBitmap)
        val freshPixels = sampledDigest(freshBitmap!!)
        assertNotEquals("same-ID replacement must not return old warm pixels", oldPixels, freshPixels)
        val newPreview = previewFile(context, assetId, 0, 640, newSha, PDFIUM_RENDER_REVISION)
        awaitFile(newPreview)
        assertNotEquals("source revisions must have separate disk paths", oldPreview.absolutePath, newPreview.absolutePath)

        // Simulate process restart: memory is gone, but the source-specific disk preview remains.
        PdfRenderBitmapCache.memory.clear()
        val reopenedBitmap = loadPdfPageBitmap(context, repo, assetId, pageIndex = 0, renderWidth = 640)
        assertNotNull("the new revision must reload from its disk preview after restart", reopenedBitmap)
        assertNotEquals("restart must not reload the old revision's disk pixels", oldPixels, sampledDigest(reopenedBitmap!!))
    }

    private fun insertAsset(id: String, file: File, sha: String) {
        repo.helper.writableDatabase.insertOrThrow("assets", null, ContentValues().apply {
            put("id", id)
            put("kind", "pdf")
            put("local_path", file.absolutePath)
            put("byte_size", file.length())
            put("sha256", sha)
            put("page_count", 1)
            put("name", file.name)
            put("created_at", System.currentTimeMillis())
        })
    }

    private fun updateAsset(id: String, file: File, sha: String) {
        val changed = repo.helper.writableDatabase.update(
            "assets",
            ContentValues().apply {
                put("local_path", file.absolutePath)
                put("byte_size", file.length())
                put("sha256", sha)
                put("page_count", 1)
                put("name", file.name)
            },
            "id = ?",
            arrayOf(id),
        )
        assertEquals(1, changed)
    }

    private fun copyAsset(name: String, outputName: String): File {
        val file = File(context.cacheDir, outputName)
        context.assets.open(name).use { input -> file.outputStream().use(input::copyTo) }
        files += file
        return file
    }

    private fun awaitFile(file: File) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!file.isFile && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue("expected production disk preview ${file.name}", file.isFile)
    }

    private fun sampledDigest(bitmap: Bitmap): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val stepX = (bitmap.width / 32).coerceAtLeast(1)
        val stepY = (bitmap.height / 32).coerceAtLeast(1)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                digest.update((bitmap.getPixel(x, y) ushr 24).toByte())
                digest.update((bitmap.getPixel(x, y) ushr 16).toByte())
                digest.update((bitmap.getPixel(x, y) ushr 8).toByte())
                digest.update(bitmap.getPixel(x, y).toByte())
                x += stepX
            }
            y += stepY
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(file: File): String = file.inputStream().buffered().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
}
