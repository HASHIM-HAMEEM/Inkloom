package com.hashim.notepad.recognition

import androidx.ink.strokes.Stroke
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import kotlinx.coroutines.tasks.await

/**
 * On-device handwriting recognition over our vector strokes via ML Kit Digital Ink.
 * Language tags: "ar", "ur", "en" (model ~20 MB each, downloaded once on demand).
 */
class InkRecognizer : InkRecognitionGateway {
    private val recognizers = HashMap<String, DigitalInkRecognizer>()

    override suspend fun ensureModel(language: String): Boolean {
        val model = modelFor(language) ?: return false
        val manager = RemoteModelManager.getInstance()
        return try {
            if (manager.isModelDownloaded(model).await()) return true
            manager.download(model, DownloadConditions.Builder().build()).await()
            manager.isModelDownloaded(model).await()
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun isModelDownloaded(language: String): Boolean {
        val model = modelFor(language) ?: return false
        return RemoteModelManager.getInstance().isModelDownloaded(model).await()
    }

    /** Recognises all strokes of a page as one block. Coordinates are page points; [pageWidth]/[pageHeight] help line segmentation. */
    override suspend fun recognizeCandidates(
        strokes: List<Stroke>,
        language: String,
        pageWidth: Float,
        pageHeight: Float,
        preContext: String,
    ): List<InkRecognitionCandidate> {
        if (strokes.isEmpty()) return emptyList()
        val model = modelFor(language) ?: return emptyList()
        val recognizer = recognizers.getOrPut(language) {
            DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build())
        }
        val ink = InkRecognitionInterop.toMlKitInk(strokes)
        val ctx = RecognitionContext.builder().setPreContext(preContext.takeLast(20)).setWritingArea(WritingArea(pageWidth, pageHeight)).build()
        val result = recognizer.recognize(ink, ctx).await()
        return InkRecognitionInterop.mapCandidates(language, result.candidates)
    }

    suspend fun recognize(strokes: List<Stroke>, language: String, pageWidth: Float, pageHeight: Float, preContext: String = ""): String =
        RecognitionCandidatePolicy.selectPrimary(
            listOf(RecognitionLanguageResult(language, recognizeCandidates(strokes, language, pageWidth, pageHeight, preContext))),
            preferredLanguage = language,
        )?.text.orEmpty()

    private fun modelFor(language: String): DigitalInkRecognitionModel? {
        val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag(language) ?: return null
        return DigitalInkRecognitionModel.builder(id).build()
    }

    /** Releases native recognizer handles; model files remain managed by ML Kit. */
    fun close() {
        recognizers.values.forEach { runCatching { it.close() } }
        recognizers.clear()
    }

    companion object { val LANGUAGES = listOf("ar" to "العربية", "ur" to "اردو", "en" to "English") }
}
