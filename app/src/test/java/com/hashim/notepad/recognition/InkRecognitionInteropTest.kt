package com.hashim.notepad.recognition

import com.google.mlkit.vision.digitalink.recognition.Ink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InkRecognitionInteropTest {
    @Test
    fun productionMapperCreatesTimestampFreeMlKitPointsInStrokeOrder() {
        val ink = InkRecognitionInterop.toMlKitInkFromPoints(
            listOf(
                listOf(InkPoint(10f, 20f), InkPoint(11f, 21f)),
                listOf(InkPoint(30f, 40f), InkPoint(31f, 41f)),
            ),
        )

        assertEquals(2, ink.strokes.size)
        val first = ink.strokes[0] as Ink.Stroke
        val second = ink.strokes[1] as Ink.Stroke
        assertEquals(2, first.points.size)
        assertEquals(2, second.points.size)
        assertEquals(10f, first.points[0].x)
        assertEquals(21f, first.points[1].y)
        assertEquals(30f, second.points[0].x)
        assertEquals(41f, second.points[1].y)
        (first.points + second.points).forEach { assertNull(it.timestamp) }
    }
}
