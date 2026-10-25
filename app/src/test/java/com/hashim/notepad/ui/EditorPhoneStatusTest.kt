package com.hashim.notepad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.SavePhase
import com.hashim.notepad.data.SaveState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp", application = android.app.Application::class)
class EditorPhoneStatusTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun compactFailedStatusUsesExistingColumnTargetAndKeepsCriticalControlsInBounds() {
        var retries = 0
        rule.setContent {
            PhoneEditorHeaderFixture(
                state = SaveState("page", phase = SavePhase.FAILED, pending = true, errorMessage = "write failed"),
                onRetry = { retries++ },
            )
        }
        val root = rule.onNodeWithTag("phone-editor-header").fetchSemanticsNode().boundsInRoot
        val retry = rule.onNodeWithContentDescription("Page 1 of 2 · Save failed · Retry: write failed")
        retry.assertIsDisplayed().assertHeightIsAtLeast(44.dp).performClick()
        rule.runOnIdle { assertEquals(1, retries) }
        listOf("Back", "Open pages and contents", "Open bookmarked pages", "Record lecture audio").forEach { description ->
            val bounds = rule.onNodeWithContentDescription(description).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("$description escaped phone header", bounds.left >= root.left && bounds.right <= root.right)
        }
    }

    @Test
    fun compactStatusRemainsVisibleWithRtlAndLargeFont() {
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalDensity provides androidx.compose.ui.unit.Density(1f, 1.5f),
            ) {
                PhoneEditorHeaderFixture(
                    state = SaveState("page", phase = SavePhase.SAVED, completedAt = 20L),
                    onRetry = {},
                )
            }
        }
        rule.onNodeWithContentDescription("Page 1 of 2 · Saved on device").assertIsDisplayed().assertHeightIsAtLeast(44.dp)
        listOf("Back", "Open pages and contents", "Open bookmarked pages", "Record lecture audio").forEach { description ->
            rule.onNodeWithContentDescription(description).assertIsDisplayed()
        }
    }
}

@Composable
private fun PhoneEditorHeaderFixture(state: SaveState, onRetry: () -> Unit) {
    Row(
        Modifier.requiredWidth(320.dp).height(72.dp).testTag("phone-editor-header"),
        horizontalArrangement = Arrangement.Start,
    ) {
        HeaderControl("Back", Modifier.size(48.dp))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center) {
            Text("Very Long Biology Notebook Title", maxLines = 1, overflow = TextOverflow.Ellipsis)
            SaveStatusIndicator(
                state = state,
                pageLabel = "Page 1 of 2",
                compact = true,
                modifier = Modifier.fillMaxWidth().height(44.dp),
                onRetry = onRetry,
            )
        }
        HeaderControl("Open pages and contents", Modifier.size(44.dp))
        HeaderControl("Open bookmarked pages", Modifier.size(44.dp))
        HeaderControl("Record lecture audio", Modifier.size(44.dp))
    }
}

@Composable
private fun HeaderControl(description: String, modifier: Modifier) {
    Box(modifier.semantics { contentDescription = description })
}
