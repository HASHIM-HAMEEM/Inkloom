package com.hashim.notepad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope

/** Screen-dp sizing converted through the PDF ancestor transform, never document-sized targets. */
internal data class PdfSelectionHandleMetrics(
    val visualRadiusPx: Float,
    val hitRadiusPx: Float,
) {
    val visualDiameterPx: Float get() = visualRadiusPx * 2f
    val hitDiameterPx: Float get() = hitRadiusPx * 2f
}

internal fun pdfSelectionHandleMetrics(density: Float, ancestorZoom: Float): PdfSelectionHandleMetrics {
    val safeDensity = density.coerceAtLeast(0.01f)
    val safeZoom = ancestorZoom.coerceIn(1f, 4f)
    return PdfSelectionHandleMetrics(
        visualRadiusPx = 12f * safeDensity / safeZoom,
        hitRadiusPx = 24f * safeDensity / safeZoom,
    )
}

/** Same quarter-turn mapping as PdfPageCoordinates; the stem stays attached to the glyph edge. */
internal fun selectionHandlePathPoint(
    anchor: Offset,
    localX: Float,
    localY: Float,
    rotation: Int,
): Offset = when ((rotation % 360 + 360) % 360) {
    90 -> Offset(anchor.x - localY, anchor.y + localX)
    180 -> Offset(anchor.x - localX, anchor.y - localY)
    270 -> Offset(anchor.x + localY, anchor.y - localX)
    else -> Offset(anchor.x + localX, anchor.y + localY)
}

internal fun selectionHandlePath(anchor: Offset, radius: Float, outwardX: Float, rotation: Int) = Path().apply {
    fun point(x: Float, y: Float): Offset = selectionHandlePathPoint(anchor, x, y, rotation)
    val top = point(outwardX * radius * 0.45f, radius * 0.60f)
    val leftTop = point(outwardX * radius * 0.45f - radius, radius * 0.60f)
    val leftBottom = point(outwardX * radius * 0.45f - radius, radius * 1.70f)
    val bottom = point(outwardX * radius * 0.45f, radius * 2.15f)
    val rightBottom = point(outwardX * radius * 0.45f + radius, radius * 1.70f)
    val rightTop = point(outwardX * radius * 0.45f + radius, radius * 0.60f)
    moveTo(anchor.x, anchor.y)
    lineTo(top.x, top.y)
    cubicTo(leftTop.x, leftTop.y, leftBottom.x, leftBottom.y, bottom.x, bottom.y)
    cubicTo(rightBottom.x, rightBottom.y, rightTop.x, rightTop.y, top.x, top.y)
    close()
}

/** Actual reader painter, also exercised under a real graphicsLayer transform in host UI tests. */
internal fun DrawScope.drawPdfSelectionHandle(
    anchor: Offset,
    outwardX: Float,
    rotation: Int,
    density: Float,
    ancestorZoom: Float,
    color: Color,
) {
    val metrics = pdfSelectionHandleMetrics(density, ancestorZoom)
    drawPath(selectionHandlePath(anchor, metrics.visualRadiusPx, outwardX, rotation), color)
}
