package com.hashim.notepad.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.pdf.PdfOcrPhase
import com.hashim.notepad.pdf.PdfOcrStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class PdfOcrStatusUiTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun lowConfidenceStateShowsReviewGuidanceAndRetry() {
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                PdfOcrStatusBanner(
                    status = PdfOcrStatus(
                        phase = PdfOcrPhase.LOW_CONFIDENCE,
                        completed = 1,
                        total = 1,
                        lowConfidencePages = listOf("page-1"),
                    ),
                    onRetry = {},
                )
            }
        }
        rule.onNodeWithText("Review recognition").assertIsDisplayed()
        rule.onNodeWithText("Some pages were low confidence. Retry those pages if the text is incomplete.").assertIsDisplayed()
        rule.onNodeWithText("Retry").assertIsDisplayed()
    }
}
