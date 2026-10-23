package com.hashim.notepad.ui

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperThemePolicyTest {
    @Test fun grainIsEnabledOnlyForTheExplicitPaperMode() {
        assertTrue(PaperThemePolicy.appliesTo(ThemeMode.SEPIA))
        assertEquals(false, PaperThemePolicy.appliesTo(ThemeMode.SYSTEM))
        assertEquals(false, PaperThemePolicy.appliesTo(ThemeMode.LIGHT))
        assertEquals(false, PaperThemePolicy.appliesTo(ThemeMode.DARK))
    }

    @Test fun grainAlphaIsPerceptibleButRemainsSubtle() {
        assertTrue(PaperThemePolicy.grainAlpha >= PaperThemePolicy.minimumPerceptibleAlpha)
        assertTrue(PaperThemePolicy.grainAlpha <= PaperThemePolicy.maximumSubtleAlpha)
        assertTrue(PaperThemePolicy.grainAlpha < 0.1f)
    }

    @Test fun paperPaletteKeepsTheCanvasIvoryAndActionsWarmCharcoal() {
        assertTrue(PaperTokens.bg.luminance() > 0.8f)
        assertTrue(PaperTokens.surface.luminance() > 0.8f)
        assertTrue(PaperTokens.accent.luminance() < 0.4f)
        assertTrue("paper action should not become a blue default", PaperTokens.accent.red >= PaperTokens.accent.blue)
        assertTrue("paper ink should stay warm-neutral", PaperTokens.ink.red - PaperTokens.ink.blue < 0.15f)
    }
}
