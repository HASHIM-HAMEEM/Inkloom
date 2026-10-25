package com.hashim.notepad.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import com.hashim.notepad.data.Asset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID

/** A normalized app-private image. The stored pixels are already in display orientation. */
data class ImportedPageImage(
    val asset: Asset,
    val widthPx: Int,
    val heightPx: Int,
    val ownership: ImportOwnership.Lease? = null,
) {
    /** The DB caller releases this only after its asset/page transaction commits. */
    fun releaseOwnership() = ownership?.close()
}

class PageImageImporter(private val context: Context) {
    suspend fun import(uri: Uri): ImportedPageImage = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val orientation = context.contentResolver.openInputStream(uri)?.use { input ->
            ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: throw IllegalStateException("Cannot read image")
        context.contentResolver.openInputStream(uri)?.use { input -> BitmapFactory.decodeStream(input, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Unsupported image" }
        val orientedWidth = if (orientation.swapsDimensions()) bounds.outHeight else bounds.outWidth
        val orientedHeight = if (orientation.swapsDimensions()) bounds.outWidth else bounds.outHeight
        var sample = 1
        while (maxOf(orientedWidth, orientedHeight) / sample > MAX_SIDE) sample *= 2
        currentCoroutineContext().ensureActive()
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IllegalStateException("Cannot decode image")
        currentCoroutineContext().ensureActive()
        val normalized = normalizeOrientation(decoded, orientation)
        if (normalized !== decoded) decoded.recycle()
        currentCoroutineContext().ensureActive()
        val alpha = normalized.hasAlpha()
        val id = UUID.randomUUID().toString()
        val extension = if (alpha) "png" else "jpg"
        val dir = File(context.filesDir, "assets").apply { mkdirs() }
        val temporary = File(dir, "$id.$extension.part")
        val target = File(dir, "$id.$extension")
        val digest = MessageDigest.getInstance("SHA-256")
        var ownership: ImportOwnership.Lease? = null
        try {
            ownership = ImportOwnership.acquire(context, id, listOf(temporary, target))
            temporary.outputStream().use { raw ->
                DigestOutputStream(raw, digest).use { output ->
                    ownership.touch()
                    val format = if (alpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    check(normalized.compress(format, if (alpha) 100 else 95, output)) { "Could not encode image" }
                    currentCoroutineContext().ensureActive()
                    ownership.touch()
                }
            }
            check(temporary.renameTo(target)) { "Could not finalize image import" }
            ownership.touch()
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Image"
            ImportedPageImage(
                Asset(id, "image", target.absolutePath, target.length(), sha, null, name),
                normalized.width,
                normalized.height,
                ownership,
            )
        } catch (error: Throwable) {
            temporary.delete()
            target.delete()
            ownership?.close()
            throw error
        } finally {
            if (!normalized.isRecycled) normalized.recycle()
        }
    }

    companion object {
        private const val MAX_SIDE = 2048

        internal fun normalizeOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
                else -> return bitmap
            }
            return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }

        internal fun Int.swapsDimensions(): Boolean = this == ExifInterface.ORIENTATION_TRANSPOSE ||
            this == ExifInterface.ORIENTATION_ROTATE_90 ||
            this == ExifInterface.ORIENTATION_TRANSVERSE ||
            this == ExifInterface.ORIENTATION_ROTATE_270

        fun fitToA4(widthPx: Int, heightPx: Int): FloatArray {
            val scale = minOf(595f / widthPx.coerceAtLeast(1), 842f / heightPx.coerceAtLeast(1))
            val width = widthPx * scale
            val height = heightPx * scale
            return floatArrayOf((595f - width) / 2f, (842f - height) / 2f, width, height)
        }
    }
}
