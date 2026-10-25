package com.hashim.notepad.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp", application = android.app.Application::class)
class PdfSelectionActionBarTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun emptySelectionLeavesCopyVisibleButDisabled() {
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, false) {
                PdfSelectionActionBar(
                    selectedMarkColor = 0x66FFF176,
                    hasSavedMark = false,
                    copyEnabled = false,
                    onColorSelected = {},
                    onCopy = {},
                    onHighlight = {},
                    onUnderline = {},
                    onStrike = {},
                    onNote = {},
                    onSearch = {},
                    onDelete = {},
                    onClose = {},
                )
            }
        }

        rule.onNodeWithText("Copy")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun compactSelectionKeepsCopyPrimaryAndExposesSecondaryActions() {
        var copied = 0
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, false) {
                PdfSelectionActionBar(
                    selectedMarkColor = 0x66FFF176,
                    hasSavedMark = true,
                    copyEnabled = true,
                    onColorSelected = {},
                    onCopy = { copied++ },
                    onHighlight = {},
                    onUnderline = {},
                    onStrike = {},
                    onNote = {},
                    onSearch = {},
                    onDelete = {},
                    onClose = {},
                )
            }
        }

        rule.onNodeWithText("Copy", useUnmergedTree = true).assertIsDisplayed().performClick()
        assertEquals(1, copied)
        rule.onNodeWithContentDescription("More selection actions").assertIsDisplayed().performClick()
        rule.onNodeWithText("Highlight", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Search selection", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Delete mark", useUnmergedTree = true).assertIsDisplayed()
    }
}
