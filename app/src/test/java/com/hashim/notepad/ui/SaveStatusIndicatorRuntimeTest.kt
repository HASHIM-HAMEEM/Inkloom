package com.hashim.notepad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.height
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.SavePhase
import com.hashim.notepad.data.SaveState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp", application = android.app.Application::class)
class SaveStatusIndicatorRuntimeTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun nativeStatusRendersEachPhaseAndFailedRetryCallback() {
        var state by mutableStateOf(SaveState("page", phase = SavePhase.CLEAN))
        var retryCount = 0
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, false) {
                SaveStatusIndicator(
                    state = state,
                    onRetry = { retryCount++ },
                    modifier = androidx.compose.ui.Modifier.height(44.dp),
                )
            }
        }

        rule.onNodeWithContentDescription("Not edited").assertIsDisplayed()
        rule.runOnIdle { state = state.copy(phase = SavePhase.DIRTY, pending = true) }
        rule.onNodeWithContentDescription("Save pending").assertIsDisplayed()
        rule.runOnIdle { state = state.copy(phase = SavePhase.SAVING, pending = true) }
        rule.onNodeWithContentDescription("Saving…").assertIsDisplayed()
        rule.runOnIdle { state = state.copy(phase = SavePhase.SAVED, pending = false, completedAt = 10L) }
        rule.onNodeWithContentDescription("Saved on device").assertIsDisplayed()
        rule.runOnIdle {
            state = state.copy(
                phase = SavePhase.FAILED,
                pending = true,
                errorMessage = "disk full",
            )
        }
        val failed = rule.onNodeWithContentDescription("Save failed · Retry: disk full")
        failed.assertIsDisplayed().assertHeightIsAtLeast(44.dp).performClick()
        rule.runOnIdle { assertEquals(1, retryCount) }
    }
}
