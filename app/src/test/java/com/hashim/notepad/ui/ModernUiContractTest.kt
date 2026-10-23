package com.hashim.notepad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModernUiContractTest {
    private fun contrast(a: Color, b: Color): Float {
        val bright = maxOf(a.luminance(), b.luminance())
        val dark = minOf(a.luminance(), b.luminance())
        return (bright + 0.05f) / (dark + 0.05f)
    }

    @Test fun defaultThemesHaveReadableLabelsAndActionColours() {
        for (tokens in listOf(LightTokens, DarkTokens)) {
            assertTrue("Primary text", contrast(tokens.ink, tokens.bg) >= 4.5f)
            assertTrue("Secondary text", contrast(tokens.ink2, tokens.surface) >= 4.5f)
            assertTrue("Metadata", contrast(tokens.ink3, tokens.bg) >= 4.5f)
            assertTrue("Selected action", contrast(tokens.accentInk, tokens.accentSoft) >= 4.5f)
            assertTrue("Primary action", contrast(tokens.onAccent, tokens.accent) >= 4.5f)
        }
    }

    @Test fun interfaceHeadingsUseTheSameSansFamilyAsControls() {
        assertEquals(SansFamily, NotePadTypography.displaySmall.fontFamily)
        assertEquals(SansFamily, NotePadTypography.headlineMedium.fontFamily)
        assertEquals(SansFamily, NotePadTypography.headlineSmall.fontFamily)
        assertEquals(SansFamily, titleFontFamily("My notebook"))
        assertEquals(SansFamily, NotePadTypography.bodyMedium.fontFamily)
    }

    @Test fun lightThemeIsNeutralAndPaperRemainsAnExplicitReadingChoice() {
        assertTrue(kotlin.math.abs(LightTokens.bg.red - LightTokens.bg.blue) < 0.03f)
        assertTrue(PaperTokens.bg.red > PaperTokens.bg.blue)
        assertEquals("Paper", ThemeMode.SEPIA.label)
        assertEquals(12.dp, Spec.buttonRadius)
    }

    @Test fun defaultWorkspaceChromeIsMonochromeIncludingSelectedStates() {
        for (tokens in listOf(LightTokens, DarkTokens)) {
            for (color in listOf(tokens.bg, tokens.surface, tokens.surface2, tokens.surface3, tokens.border,
                tokens.ink, tokens.ink2, tokens.ink3, tokens.accent, tokens.accentInk,
                tokens.accentSoft, tokens.onAccent, tokens.sidebar, tokens.desk)) {
                assertEquals(color.red, color.green, 0.001f)
                assertEquals(color.green, color.blue, 0.001f)
            }
        }
    }

    @Test fun adaptiveBreakpointsUseWindowWidthRatherThanDeviceName() {
        assertEquals(WindowClass.COMPACT, windowClassFor(360f))
        assertEquals(WindowClass.MEDIUM, windowClassFor(720f))
        assertEquals(WindowClass.MEDIUM, windowClassFor(839f))
        assertEquals(WindowClass.EXPANDED, windowClassFor(840f))
    }
}
