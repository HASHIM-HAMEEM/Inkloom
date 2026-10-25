package com.hashim.notepad.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class PdfSelectionResponsiveTest {
    @get:Rule val rule = createComposeRule()

    private fun showBar(fontScale: Float, onCopy: () -> Unit = {}) {
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                val base = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                    PdfSelectionActionBar(
                        selectedMarkColor = 0x66FFF176,
                        hasSavedMark = true,
                        copyEnabled = true,
                        onColorSelected = {},
                        onCopy = onCopy,
                        onHighlight = {},
                        onUnderline = {},
                        onStrike = {},
                        onNote = {},
                        onSearch = {},
                        onDelete = {},
                        onClose = {},
                        modifier = Modifier.testTag("selection-bar"),
                    )
                }
            }
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w840dp-h1024dp", application = android.app.Application::class)
    fun tabletCopyAndCloseStayVisibleAfterScrollingToLastAnnotationAction() {
        var copies = 0
        showBar(fontScale = 1.5f, onCopy = { copies++ })
        rule.onNodeWithText("Delete").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Copy").assertIsDisplayed().performClick()
        rule.onNodeWithContentDescription("Close selection").assertIsDisplayed()
        assertEquals(1, copies)
        val width = rule.onNodeWithTag("selection-bar").fetchSemanticsNode().boundsInRoot.width
        assertTrue("Selection bar exceeded its tablet content cap", width <= with(rule.density) { 720.dp.toPx() } + 1f)
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-ldrtl-w320dp-h640dp", application = android.app.Application::class)
    fun compactRtlLargeFontKeepsCopyCloseAndSecondaryActionsReachable() {
        showBar(fontScale = 2f)
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val nodes = listOf(
            rule.onNodeWithText("Copy"),
            rule.onNodeWithContentDescription("More selection actions"),
            rule.onNodeWithContentDescription("Close selection"),
        )
        nodes.forEach { node ->
            node.assertIsDisplayed()
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertTrue("Selection action clipped horizontally", bounds.left >= root.left && bounds.right <= root.right)
        }
        rule.onNodeWithContentDescription("More selection actions").performClick()
        rule.onNodeWithText("Delete mark").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Lavender").performScrollTo().assertIsDisplayed()
    }
}
