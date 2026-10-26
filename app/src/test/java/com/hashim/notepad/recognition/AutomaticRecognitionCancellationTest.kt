package com.hashim.notepad.recognition

import androidx.ink.strokes.Stroke
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AutomaticRecognitionCancellationTest {
    @Test fun cancelledModelLookupCannotContinueIntoInferenceOrPublication() = runBlocking {
        val coordinator = AutomaticInkRecognitionCoordinator(recognitionDelayMillis = 0)
        val request = coordinator.submit("page", 1, emptyList(), 600f, 800f, "en")
        val gateway = object : InkRecognitionGateway {
            override suspend fun ensureModel(language: String) = error("No downloads during auto recognition")
            override suspend fun isModelDownloaded(language: String): Boolean = throw CancellationException("obsolete")
            override suspend fun recognizeCandidates(strokes: List<Stroke>, language: String, pageWidth: Float, pageHeight: Float, preContext: String): List<InkRecognitionCandidate> = error("Cancelled work reached inference")
        }
        var cancelled = false
        try {
            coordinator.run(request, gateway, { true }) { _, _, _ -> fail("Cancelled work published") }
        } catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled)
    }
}
