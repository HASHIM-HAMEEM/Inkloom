package com.hashim.notepad.pdf

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** A point in bitmap pixel-boundary coordinates. */
data class OcrPoint(val x: Float, val y: Float)

data class OcrQuad(
    val topLeft: OcrPoint,
    val topRight: OcrPoint,
    val bottomRight: OcrPoint,
    val bottomLeft: OcrPoint,
)

data class OcrFloatRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

data class OcrMappedRect(
    val rect: OcrFloatRect,
    val quad: OcrQuad,
)

/**
 * A 2D affine transform in row-vector-free form:
 * x' = a*x + c*y + tx; y' = b*x + d*y + ty.
 * The transform is deliberately independent of Android Matrix so it can be tested on the host JVM.
 */
data class OcrAffine(
    val a: Float,
    val b: Float,
    val c: Float,
    val d: Float,
    val tx: Float,
    val ty: Float,
) {
    fun map(point: OcrPoint): OcrPoint = OcrPoint(
        a * point.x + c * point.y + tx,
        b * point.x + d * point.y + ty,
    )

    fun inverse(): OcrAffine {
        val determinant = a * d - b * c
        require(kotlin.math.abs(determinant) > 0.000001f) { "OCR affine transform is not invertible" }
        val inverseA = d / determinant
        val inverseB = -b / determinant
        val inverseC = -c / determinant
        val inverseD = a / determinant
        return OcrAffine(
            inverseA,
            inverseB,
            inverseC,
            inverseD,
            -(inverseA * tx + inverseC * ty),
            -(inverseB * tx + inverseD * ty),
        )
    }

    operator fun times(after: OcrAffine): OcrAffine = OcrAffine(
        a * after.a + c * after.b,
        b * after.a + d * after.b,
        a * after.c + c * after.d,
        b * after.c + d * after.d,
        a * after.tx + c * after.ty + tx,
        b * after.tx + d * after.ty + ty,
    )

    fun mapRect(left: Float, top: Float, right: Float, bottom: Float): OcrMappedRect {
        val quad = OcrQuad(
            topLeft = map(OcrPoint(left, top)),
            topRight = map(OcrPoint(right, top)),
            bottomRight = map(OcrPoint(right, bottom)),
            bottomLeft = map(OcrPoint(left, bottom)),
        )
        val points = listOf(quad.topLeft, quad.topRight, quad.bottomRight, quad.bottomLeft)
        return OcrMappedRect(
            rect = OcrFloatRect(
                points.minOf { it.x },
                points.minOf { it.y },
                points.maxOf { it.x },
                points.maxOf { it.y },
            ),
            quad = quad,
        )
    }

    companion object {
        val IDENTITY = OcrAffine(1f, 0f, 0f, 1f, 0f, 0f)

        fun translation(x: Float, y: Float): OcrAffine = OcrAffine(1f, 0f, 0f, 1f, x, y)

        fun rotation(degrees: Float): OcrAffine {
            val radians = Math.toRadians(degrees.toDouble())
            val cos = cos(radians).toFloat()
            val sin = sin(radians).toFloat()
            return OcrAffine(cos, sin, -sin, cos, 0f, 0f)
        }

        /**
         * Rotate the complete source rectangle about its centre and translate it into a padded destination.
         * The padding is intentional: integer bitmap dimensions and raster edge sampling must not clip a corner.
         */
        fun paddedRotation(
            width: Int,
            height: Int,
            degrees: Float,
            padding: Float = 1f,
        ): PaddedOcrTransform {
            require(width > 0 && height > 0) { "OCR bitmap dimensions must be positive" }
            require(padding >= 0f) { "OCR transform padding must not be negative" }
            if (kotlin.math.abs(degrees) < 0.000001f) {
                return PaddedOcrTransform(IDENTITY, width, height)
            }
            val cx = width / 2f
            val cy = height / 2f
            val aroundCentre = translation(cx, cy) * rotation(degrees) * translation(-cx, -cy)
            val corners = listOf(
                aroundCentre.map(OcrPoint(0f, 0f)),
                aroundCentre.map(OcrPoint(width.toFloat(), 0f)),
                aroundCentre.map(OcrPoint(width.toFloat(), height.toFloat())),
                aroundCentre.map(OcrPoint(0f, height.toFloat())),
            )
            val minX = corners.minOf { it.x }
            val minY = corners.minOf { it.y }
            val maxX = corners.maxOf { it.x }
            val maxY = corners.maxOf { it.y }
            val translated = translation(padding - minX, padding - minY) * aroundCentre
            val outputWidth = max(1, ceil(maxX - minX + padding * 2f).toInt())
            val outputHeight = max(1, ceil(maxY - minY + padding * 2f).toInt())
            return PaddedOcrTransform(translated, outputWidth, outputHeight)
        }
    }
}

data class PaddedOcrTransform(
    val originalToProcessed: OcrAffine,
    val processedWidth: Int,
    val processedHeight: Int,
) {
    val processedToOriginal: OcrAffine get() = originalToProcessed.inverse()
}
