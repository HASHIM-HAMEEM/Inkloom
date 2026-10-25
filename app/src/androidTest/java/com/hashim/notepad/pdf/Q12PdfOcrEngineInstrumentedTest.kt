package com.hashim.notepad.pdf

import android.content.Context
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
import com.hashim.notepad.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the production PdfOcrEngine/Tesseract seam. It is intentionally not an OCR-accuracy benchmark: native
 * output remains device/model dependent, while the test verifies that a sparse Arabic page enters the bounded retry
 * pass and that the selected boxes remain in the original bitmap coordinate frame with their source strings intact.
 */
@RunWith(AndroidJUnit4::class)
class Q12PdfOcrEngineInstrumentedTest {
    @Test
    fun sparseArabicPageRoutesThroughProductionRetryAndPreservesSourceCoordinates() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(1800, 500, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.translate(50f, 70f)
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 110f
                typeface = ResourcesCompat.getFont(context, R.font.noto_naskh_arabic)
            }
            StaticLayout.Builder.obtain("لغة", 0, 3, paint, 1700)
                .setTextDirection(TextDirectionHeuristics.RTL)
                .build()
                .draw(canvas)

            PdfOcrEngine(context).use { engine ->
                val boxes = engine.recognize(bitmap, "ara")
                assertTrue(
                    "The sparse Arabic fixture must enter the real PSM_SINGLE_BLOCK retry",
                    engine.lastRecognitionStats.retryCount >= 1,
                )
                assertTrue("The native OCR fixture must return at least one box", boxes.isNotEmpty())
                assertTrue(
                    "Production OCR boxes must remain in the original bitmap frame",
                    boxes.all { box ->
                        box.left >= 0 && box.top >= 0 && box.right <= bitmap.width && box.bottom <= bitmap.height &&
                            box.right > box.left && box.bottom > box.top
                    },
                )
                assertTrue(
                    "The selected production result must retain Arabic source text",
                    boxes.any { PdfOcrPolicy.containsArabicScript(it.text) },
                )
            }
        } finally {
            bitmap.recycle()
        }
    }
}
