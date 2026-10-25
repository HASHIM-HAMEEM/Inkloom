package com.hashim.notepad.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrAffineTest {
    @Test
    fun paddedPositiveAndNegativeRotationsRetainAllSourceCorners() {
        listOf(2.5f, -2.5f).forEach { degrees ->
            val padded = OcrAffine.paddedRotation(101, 63, degrees)
            val corners = listOf(
                OcrPoint(0f, 0f),
                OcrPoint(101f, 0f),
                OcrPoint(101f, 63f),
                OcrPoint(0f, 63f),
            ).map(padded.originalToProcessed::map)
            assertTrue("left corner clipped for $degrees", corners.all { it.x >= 0f && it.x <= padded.processedWidth })
            assertTrue("top/bottom corner clipped for $degrees", corners.all { it.y >= 0f && it.y <= padded.processedHeight })
            assertTrue("rotation should pad at least one dimension", padded.processedWidth > 101 || padded.processedHeight > 63)
        }
    }

    @Test
    fun paddedTransformRoundTripsNonSquarePoints() {
        val padded = OcrAffine.paddedRotation(320, 180, -1.75f)
        listOf(OcrPoint(0f, 0f), OcrPoint(17.25f, 92.5f), OcrPoint(319f, 179f), OcrPoint(320f, 180f)).forEach { source ->
            val roundTrip = padded.processedToOriginal.map(padded.originalToProcessed.map(source))
            assertEquals(source.x, roundTrip.x, 0.0001f)
            assertEquals(source.y, roundTrip.y, 0.0001f)
        }
    }

    @Test
    fun inverseMappedEnvelopeRetainsRotatedWordCorners() {
        val padded = OcrAffine.paddedRotation(200, 120, 3f)
        val original = OcrFloatRect(4f, 8f, 196f, 112f)
        val processed = padded.originalToProcessed.mapRect(original.left, original.top, original.right, original.bottom)
        val recovered = padded.processedToOriginal.mapRect(
            processed.rect.left,
            processed.rect.top,
            processed.rect.right,
            processed.rect.bottom,
        )
        // Rotating an AABB and inverse-rotating its enclosing AABB necessarily expands it, especially vertically.
        // Correctness means all four original corners survive, not an arbitrary fixed maximum expansion.
        listOf(OcrPoint(original.left, original.top), OcrPoint(original.right, original.top),
            OcrPoint(original.right, original.bottom), OcrPoint(original.left, original.bottom)).forEach { point ->
            val roundTrip = padded.processedToOriginal.map(padded.originalToProcessed.map(point))
            assertEquals(point.x, roundTrip.x, 0.0001f)
            assertEquals(point.y, roundTrip.y, 0.0001f)
            assertTrue(point.x >= recovered.rect.left - 0.0001f && point.x <= recovered.rect.right + 0.0001f)
            assertTrue(point.y >= recovered.rect.top - 0.0001f && point.y <= recovered.rect.bottom + 0.0001f)
        }
    }
}
