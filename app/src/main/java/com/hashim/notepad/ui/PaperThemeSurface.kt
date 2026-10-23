package com.hashim.notepad.ui

import android.graphics.BlendMode
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.hashim.notepad.ink.PaperTexture
import kotlin.math.roundToInt

/**
 * Rendering policy for the Paper theme's shared grain layer.
 *
 * The grain is intentionally a low-alpha multiply overlay: the ivory palette supplies the tint,
 * while [PaperTexture] supplies only the deterministic monochrome variation. Keeping the alpha in
 * one policy object makes the visual contract testable without coupling tests to a screenshot.
 */
object PaperThemePolicy {
    /** Subtle but perceptible on a phone display; applied to the opaque cached shader. */
    const val grainAlpha = 0.075f
    const val minimumPerceptibleAlpha = 0.04f
    const val maximumSubtleAlpha = 0.12f

    fun appliesTo(mode: ThemeMode): Boolean = mode == ThemeMode.SEPIA
}

/**
 * Textures every Paper-theme composition, including library rows and in-composition sheets.
 *
 * The shader is remembered once per composition and the Paint is cached by drawWithCache. No
 * bitmap is created while drawing, and this modifier does not alter measurement or pointer input.
 */
@Composable
fun PaperThemeSurface(content: @Composable () -> Unit) {
    val grainShader = remember { PaperTexture.shader() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    shader = grainShader
                    alpha = (PaperThemePolicy.grainAlpha * 255f).roundToInt()
                    blendMode = BlendMode.MULTIPLY
                }
                onDrawWithContent {
                    drawContent()
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, grainPaint)
                    }
                }
            },
    ) {
        content()
    }
}
