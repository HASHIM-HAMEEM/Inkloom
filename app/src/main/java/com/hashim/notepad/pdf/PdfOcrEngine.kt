package com.hashim.notepad.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Build
import android.util.Log
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel
import java.io.File

/**
 * OCR output after preprocessing. Words are already in the original input bitmap's coordinates; callers must not
 * inverse-map them again. [originalToProcessed] contains deskew only and must not be confused with PDF page.rotation.
 */
data class OcrRecognitionResult(
    val words: List<OcrBox>,
    val originalWidth: Int,
    val originalHeight: Int,
    val processedWidth: Int,
    val processedHeight: Int,
    val originalToProcessed: OcrAffine,
    val processedToOriginal: OcrAffine,
    val deskewDegrees: Float,
)

class PdfOcrEngine(private val context: Context) : AutoCloseable {
    private val api = TessBaseAPI()
    private var initializedLanguage: String? = null
    private var bundledModelsVerified = false
    /** Separate English-only engine for mixed Arabic/Urdu pages, so Latin recovery never competes in the script pass. */
    private var latinApi: TessBaseAPI? = null

    data class RecognitionStats(
        val retryCount: Int = 0,
        val usedUrduFallback: Boolean = false,
    )

    var lastRecognitionStats: RecognitionStats = RecognitionStats()
        private set

    /** Compatibility API. Returned boxes are in the original input bitmap coordinates. */
    fun recognize(bitmap: Bitmap, language: String): List<OcrBox> = recognizeDetailed(bitmap, language).words

    /**
     * Recognize against a derived, possibly padded deskew bitmap and map each raw word back to original pixels once.
     * The input bitmap is borrowed and is never recycled by this engine.
     */
    fun recognizeDetailed(bitmap: Bitmap, language: String): OcrRecognitionResult {
        lastRecognitionStats = RecognitionStats()
        installModels()
        var grayscaleBitmap: Bitmap? = null
        var prepared: PreparedBitmap? = null
        try {
            grayscaleBitmap = grayscale(bitmap)
            prepared = preprocess(grayscaleBitmap!!)
            // preprocess owns the source on success (and recycles it only when it made a rotated replacement).
            grayscaleBitmap = null
            val processedWords = recognizeProcessed(prepared!!.bitmap, language)
            val processedToOriginal = prepared!!.originalToProcessed.inverse()
            val originalWords = processedWords.map { box ->
                OcrGeometry.processedBoxToOriginal(
                    box = box,
                    processedToOriginal = processedToOriginal,
                    originalWidth = bitmap.width,
                    originalHeight = bitmap.height,
                )
            }
            return OcrRecognitionResult(
                words = originalWords,
                originalWidth = bitmap.width,
                originalHeight = bitmap.height,
                processedWidth = prepared!!.bitmap.width,
                processedHeight = prepared!!.bitmap.height,
                originalToProcessed = prepared!!.originalToProcessed,
                processedToOriginal = processedToOriginal,
                deskewDegrees = prepared!!.deskewDegrees,
            )
        } finally {
            grayscaleBitmap?.recycle()
            prepared?.bitmap?.recycle()
            api.clear()
            latinApi?.clear()
        }
    }

    private data class PreparedBitmap(
        val bitmap: Bitmap,
        val originalToProcessed: OcrAffine,
        val deskewDegrees: Float,
    )

    private fun recognizeProcessed(grayscale: Bitmap, language: String): List<OcrBox> {
        if (PdfOcrPolicy.isUrduPass(language)) return recognizeUrdu(grayscale)
        if (PdfOcrPolicy.shouldUseSeparatedArabicPass(language)) {
            val arabicPass = recognizeArabicMixed(grayscale)
            val urduAvailable = OcrModelCatalog.isAvailable(context, "urd")
            val retryUrdu = PdfOcrPolicy.shouldRetryWithUrdu(language, arabicPass, urduAvailable)
            logUrduRoutingEvidence(language, arabicPass, urduAvailable, retryUrdu)
            if (!retryUrdu) return arabicPass
            val urduPass = runCatching { recognizeUrdu(grayscale) }.getOrElse { error ->
                Log.w(TAG, "Urdu fallback failed; keeping Arabic mixed pass", error)
                return arabicPass
            }
            lastRecognitionStats = lastRecognitionStats.copy(
                retryCount = lastRecognitionStats.retryCount + 1,
                usedUrduFallback = true,
            )
            Log.i(TAG, "Arabic mixed pass weak; Urdu fallback returned ${urduPass.size} words")
            return if (PdfOcrPolicy.preferUrdu(arabicPass, urduPass)) urduPass else arabicPass
        }
        val arabicPass = recognizeBest(grayscale, language)
        val urduAvailable = OcrModelCatalog.isAvailable(context, "urd")
        val retryUrdu = PdfOcrPolicy.shouldRetryWithUrdu(language, arabicPass, urduAvailable)
        logUrduRoutingEvidence(language, arabicPass, urduAvailable, retryUrdu)
        if (!retryUrdu) return arabicPass
        val urduPass = runCatching { recognizeUrdu(grayscale) }.getOrElse { error ->
            Log.w(TAG, "Urdu fallback failed", error); return arabicPass
        }
        lastRecognitionStats = lastRecognitionStats.copy(
            retryCount = lastRecognitionStats.retryCount + 1,
            usedUrduFallback = true,
        )
        Log.i(TAG, "Arabic pass weak (${arabicPass.size} words); Urdu pass returned ${urduPass.size} words")
        return if (PdfOcrPolicy.preferUrdu(arabicPass, urduPass)) urduPass else arabicPass
    }

    /** Run at most one Arabic and one English recognition pass. Keeping the models separate prevents English from
     * winning Arabic glyphs as Latin-looking junk (and vice versa), while the policy restores page reading order. */
    private fun recognizeArabicMixed(grayscale: Bitmap): List<OcrBox> {
        val arabic = recognizeBest(grayscale, "ara")
        val english = runCatching { recognizeLatin(grayscale) }.getOrElse { error ->
            Log.w(TAG, "English pass for Arabic mixed page failed; keeping Arabic words only", error)
            return arabic.filter { PdfOcrPolicy.containsArabicScript(it.text) }
        }
        val merged = PdfOcrPolicy.mergeSeparatedArabicAndLatin(arabic, english)
        Log.i(TAG, "Arabic mixed OCR separated passes arabic=${arabic.size} english=${english.size} merged=${merged.size}")
        return merged
    }

    /** Urdu-only pass, then confident English words merged in (see [PdfOcrPolicy.mergeLatinWords]). */
    private fun recognizeUrdu(grayscale: Bitmap): List<OcrBox> {
        val urdu = recognizeBest(grayscale, "urd")
        val english = runCatching { recognizeLatin(grayscale) }.getOrElse { error ->
            Log.w(TAG, "English pass for Urdu page failed; keeping Urdu words only", error); return urdu
        }
        return PdfOcrPolicy.mergeLatinWords(urdu, english)
    }

    private fun recognizeLatin(grayscale: Bitmap): List<OcrBox> {
        val latin = latinApi ?: TessBaseAPI().also { created ->
            val initialized = runCatching { created.init(context.filesDir.absolutePath, "eng") }.getOrDefault(false)
            if (!initialized) {
                created.recycle()
                throw IllegalStateException("Could not initialize English OCR model for mixed-script pages")
            }
            created.setVariable("user_defined_dpi", PdfOcrPolicy.renderDpi("eng").toString())
            latinApi = created
        }
        return readWords(latin, grayscale, TessBaseAPI.PageSegMode.PSM_AUTO)
    }

    private fun ensureLanguage(language: String) {
        require(language.split('+').all { OcrModelCatalog.isAvailable(context, it) }) {
            "A verified OCR model is unavailable: $language"
        }
        if (initializedLanguage != language) {
            val initialized = try {
                api.init(context.filesDir.absolutePath, language)
            } catch (error: Throwable) {
                Log.e(TAG, "Tesseract initialization threw for language=$language, abis=${Build.SUPPORTED_ABIS.joinToString()}", error)
                throw IllegalStateException("Could not initialize OCR model: $language", error)
            }
            if (!initialized) {
                val error = IllegalStateException("Tesseract returned false while initializing language=$language")
                Log.e(TAG, "Tesseract initialization failed for abis=${Build.SUPPORTED_ABIS.joinToString()}", error)
                throw error
            }
            api.setVariable("user_defined_dpi", PdfOcrPolicy.renderDpi(language.substringBefore('+')).toString())
            initializedLanguage = language
            Log.i(TAG, "Initialized Tesseract language=$language, abis=${Build.SUPPORTED_ABIS.joinToString()}")
        }
    }

    private fun recognizeBest(grayscale: Bitmap, language: String): List<OcrBox> {
        ensureLanguage(language)
        val automatic = recognizeWithMode(grayscale, TessBaseAPI.PageSegMode.PSM_AUTO)
        if (!PdfOcrPolicy.shouldRetryWithSingleBlock(language, automatic)) return automatic
        val singleBlock = recognizeWithMode(grayscale, TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
        lastRecognitionStats = lastRecognitionStats.copy(retryCount = lastRecognitionStats.retryCount + 1)
        Log.i(TAG, "$language OCR PSM_AUTO returned sparse/weak output; PSM_SINGLE_BLOCK returned ${singleBlock.size} words")
        return if (PdfOcrPolicy.preferSingleBlock(automatic, singleBlock)) singleBlock else automatic
    }

    override fun close() {
        api.recycle()
        latinApi?.recycle()
        latinApi = null
    }

    private fun installModels() {
        if (bundledModelsVerified) return
        val directory = File(context.filesDir, "tessdata")
        OcrModelCatalog.bundledModels.values.forEach { spec ->
            OcrModelFiles.install(File(directory, "${spec.code}.traineddata"), spec) {
                context.assets.open("tessdata/${spec.code}.traineddata")
            }
        }
        bundledModelsVerified = true
    }

    private fun recognizeWithMode(bitmap: Bitmap, mode: Int): List<OcrBox> = readWords(api, bitmap, mode)

    private fun logUrduRoutingEvidence(
        language: String,
        words: List<OcrBox>,
        urduAvailable: Boolean,
        retry: Boolean,
    ) {
        val quality = PdfOcrPolicy.candidateQuality(words, language)
        val scriptMean = PdfOcrPolicy.scriptMeanConfidence(words, "ara")
        Log.i(
            TAG,
            "Urdu routing raw words=${quality.wordCount} overallMean=${"%.2f".format(java.util.Locale.ROOT, quality.meanConfidence)} " +
                "arabicMean=${"%.2f".format(java.util.Locale.ROOT, scriptMean)} score=${"%.4f".format(java.util.Locale.ROOT, quality.score)} " +
                "modelAvailable=$urduAvailable retry=$retry",
        )
    }

    private fun readWords(engine: TessBaseAPI, bitmap: Bitmap, mode: Int): List<OcrBox> {
        engine.setPageSegMode(mode)
        engine.setImage(bitmap)
        engine.getUTF8Text()
        val iterator = engine.resultIterator ?: return emptyList()
        try {
            val words = mutableListOf<OcrBox>()
            iterator.begin()
            do {
                val text = iterator.getUTF8Text(PageIteratorLevel.RIL_WORD)?.trim().orEmpty()
                val box = iterator.getBoundingBox(PageIteratorLevel.RIL_WORD)
                if (text.isNotEmpty() && box != null && box.size >= 4) {
                    words += OcrBox(
                        text,
                        box[0],
                        box[1],
                        box[2],
                        box[3],
                        iterator.confidence(PageIteratorLevel.RIL_WORD).coerceIn(0f, 100f),
                    )
                }
            } while (iterator.next(PageIteratorLevel.RIL_WORD))
            return PdfOcrPolicy.orderForReading(words)
        } finally {
            iterator.delete()
        }
    }

    /** Deskew and Otsu-binarise (scan-like pages only); derived bitmaps are owned and cleaned by the caller. */
    private fun preprocess(source: Bitmap): PreparedBitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        // Reuse the readback buffer for luminance instead of retaining another full-frame IntArray.
        for (i in pixels.indices) pixels[i] = pixels[i] and 0xFF
        val plan = OcrPreprocess.plan(pixels, width, height)
        Log.i(TAG, "OCR preprocess skew=${plan.skewDegrees} binarize=${plan.binarize} threshold=${plan.threshold}")
        if (plan.binarize) {
            for (i in pixels.indices) pixels[i] = if (pixels[i] < plan.threshold) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            source.setPixels(pixels, 0, width, 0, 0, width, height)
        }
        if (plan.skewDegrees == 0f) return PreparedBitmap(source, OcrAffine.IDENTITY, 0f)

        val padded = OcrPreprocess.deskewTransform(width, height, plan.skewDegrees)
        val rotated = Bitmap.createBitmap(padded.processedWidth, padded.processedHeight, Bitmap.Config.ARGB_8888)
        try {
            Canvas(rotated).drawColor(Color.WHITE)
            Canvas(rotated).drawBitmap(source, androidMatrix(padded.originalToProcessed), Paint(Paint.FILTER_BITMAP_FLAG))
        } catch (error: Throwable) {
            rotated.recycle()
            throw error
        }
        source.recycle()
        return PreparedBitmap(rotated, padded.originalToProcessed, plan.skewDegrees)
    }

    private fun androidMatrix(transform: OcrAffine): Matrix = Matrix().apply {
        setValues(floatArrayOf(
            transform.a, transform.c, transform.tx,
            transform.b, transform.d, transform.ty,
            0f, 0f, 1f,
        ))
    }

    private fun grayscale(source: Bitmap): Bitmap {
        val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        try {
            val matrix = ColorMatrix().apply { setSaturation(0f) }
            val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
            Canvas(result).drawBitmap(source, 0f, 0f, paint)
        } catch (error: Throwable) {
            result.recycle()
            throw error
        }
        return result
    }

    private companion object {
        const val TAG = "PdfOcrEngine"
    }
}

fun ocrLanguageForNotebook(language: String): String = when (language.lowercase().substringBefore('-').substringBefore('_')) {
    "ar" -> "ara+eng"
    "fa" -> "fas+eng"
    // Urdu runs alone; English is recovered by a separate pass in PdfOcrEngine.recognizeUrdu.
    "ur" -> "urd"
    else -> "eng"
}
