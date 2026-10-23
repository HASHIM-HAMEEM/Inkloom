package com.hashim.notepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Runtime switches for the native ink engine.
 *
 * The androidx.ink renderer ships only Android native libraries, so host-side screenshot tests
 * (Robolectric on a desktop JVM) turn [surfaceEnabled] off and the editor draws a plain paper
 * sheet instead. The app never changes this value.
 */
internal object InkRuntime {
    @Volatile var surfaceEnabled: Boolean = true
}

/** Stand-in for the ink surface when the native engine is unavailable: an empty page on the desk. */
@Composable
internal fun InkSurfacePlaceholder(modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    val shape = RoundedCornerShape(2.dp)
    Box(modifier.fillMaxSize().background(t.desk), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxHeight(0.9f).aspectRatio(0.707f)
                .softShadow(shape, 4.dp)
                .background(t.page, shape)
                .border(Spec.hairline, t.border, shape),
        )
    }
}
