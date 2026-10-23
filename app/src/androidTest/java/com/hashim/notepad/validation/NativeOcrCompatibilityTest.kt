package com.hashim.notepad.validation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.googlecode.tesseract.android.TessBaseAPI
import com.hashim.notepad.R
import java.io.File
import java.util.UUID
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeOcrCompatibilityTest {
    @Test fun upgradedRuntimeLoadsBundledArabicModelAndRecognizesScript() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "ocr-jni-${UUID.randomUUID()}").apply { mkdirs() }
        val tessdata = File(directory, "tessdata").apply { mkdirs() }
        context.assets.open("tessdata/ara.traineddata").use { source ->
            File(tessdata, "ara.traineddata").outputStream().use { source.copyTo(it) }
        }
        val engine = TessBaseAPI()
        val bitmap = Bitmap.createBitmap(1800, 500, Bitmap.Config.ARGB_8888)
        try {
            assertTrue("Bundled model must initialize the actual native OCR runtime", engine.init(directory.absolutePath, "ara"))
            assertTrue("Native OCR resolution must be configurable", engine.setVariable("user_defined_dpi", "300"))
            engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.translate(50f, 70f)
            val text = "اللغة العربية جميلة"
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 110f
                // ATD images need not include the full system Arabic font set.
                typeface = ResourcesCompat.getFont(context, R.font.noto_naskh_arabic)
            }
            StaticLayout.Builder.obtain(text, 0, text.length, paint, 1700)
                .setTextDirection(TextDirectionHeuristics.RTL).build().draw(canvas)
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue("Synthetic fixture must contain rendered dark glyphs", pixels.count { Color.red(it) < 128 } > 100)
            File(context.cacheDir, "ocr-native-synthetic-fixture.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            val grayscale = ByteArray(pixels.size) { Color.red(pixels[it]).toByte() }
            engine.setImage(grayscale, bitmap.width, bitmap.height, 1, bitmap.width)
            val recognized = engine.getUTF8Text().orEmpty()
            assertTrue("Native OCR must return Arabic script; synthetic output was: $recognized", recognized.any { it in '\u0600'..'\u06ff' })
        } finally {
            engine.recycle()
            bitmap.recycle()
            directory.deleteRecursively()
        }
    }
}
