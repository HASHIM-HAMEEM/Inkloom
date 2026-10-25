package com.hashim.notepad.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** Fixed-size fade only: page-sized scale/layout transitions shift anchors and break acquisition. */
@Composable
internal fun PdfSelectionOverlayVisibility(
    visible: Boolean,
    reducedMotion: Boolean = false,
    onOpacityChanged: ((Float) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val opacity by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(if (reducedMotion) 0 else if (visible) 120 else 100),
        label = "PDF selection opacity",
    )
    if (onOpacityChanged != null) {
        val sampledOpacity = opacity
        SideEffect { onOpacityChanged(sampledOpacity) }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = opacity }) { content() }
}
