package com.hashim.notepad.recognition

import androidx.ink.strokes.Stroke
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.common.RecognitionCandidate

/**
 * Boundary between persisted AndroidX Ink strokes and ML Kit Digital Ink.
 *
 * AndroidX StrokeInput.elapsedTimeMillis is relative to each stroke, not a shared
 * page clock. Passing it as ML Kit timestamps would invent cross-stroke timing, so
 * this legacy-compatible boundary deliberately uses timestamp-free points.
 */
internal object InkRecognitionInterop {
    fun toMlKitInk(strokes: List<Stroke>): Ink = toMlKitInkFromPoints(
        strokes.map { stroke ->
            val inputs = stroke.inputs
            (0 until inputs.size).map { index ->
                val point = inputs[index]
                InkPoint(point.x, point.y)
            }
        },
    )

    /** Testable production seam: builds real ML Kit Ink values without model/network access. */
    fun toMlKitInkFromPoints(strokes: List<List<InkPoint>>): Ink = Ink.builder().apply {
        strokes.forEach { points ->
            addStroke(
                Ink.Stroke.builder().apply {
                    points.forEach { point -> addPoint(Ink.Point.create(point.x, point.y)) }
                }.build(),
            )
        }
    }.build()

    /** Keep ML Kit's per-model order and nullable score exactly as returned. */
    fun mapCandidates(language: String, candidates: List<RecognitionCandidate>): List<InkRecognitionCandidate> =
        candidates.map { candidate -> InkRecognitionCandidate(candidate.text, candidate.score, language) }
}
