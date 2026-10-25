package com.hashim.notepad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.recognition.InkRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-w320dp-h640dp", application = android.app.Application::class)
class AccessibilityInteractionTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var repo: NotePadRepository
    private val databaseName = "accessibility-${UUID.randomUUID()}.db"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        repo = NotePadRepository(context, databaseName)
    }

    @After
    fun tearDown() {
        repo.helper.close()
        ApplicationProvider.getApplicationContext<android.content.Context>().deleteDatabase(databaseName)
    }

    @Test
    fun iconButtonKeepsFortyEightDpHitRegionAndActionSemantics() {
        var clicks = 0
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                AppIconButton(
                    icon = com.hashim.notepad.ui.icons.AppIcons.Close,
                    contentDescription = "Close accessibility test",
                    onClick = { clicks++ },
                    size = 32.dp,
                    modifier = Modifier,
                )
            }
        }
        val node = rule.onNodeWithContentDescription("Close accessibility test")
        node.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        rule.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun commonControlsRemainReachableWithRtlAndLargeFont() {
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalDensity provides Density(1f, 2f),
            ) {
                NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                    Column {
                        AppIconButton(
                            com.hashim.notepad.ui.icons.AppIcons.More,
                            "More accessibility actions",
                            onClick = {},
                            size = 36.dp,
                        )
                        AppChip("Selected", selected = true, onClick = {})
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("More accessibility actions").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithText("Selected").assertIsDisplayed()
    }

    @Test
    fun missingSplitPairOffersRecoverableExitInsteadOfPermanentSpinner() {
        var closed = 0
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                SplitViewScreen(
                    repo = repo,
                    recognizer = InkRecognizer(),
                    persistScope = CoroutineScope(Dispatchers.Unconfined),
                    openedNotebookId = "deleted-notebook",
                    openedPageId = "deleted-page",
                    onClose = { _, _ -> closed++ },
                )
            }
        }
        rule.waitUntil(5_000) {
            runCatching {
                rule.onNodeWithText("Side-by-side view unavailable").fetchSemanticsNode()
                true
            }.getOrDefault(false)
        }
        rule.onNodeWithText("Close split view").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(1, closed) }
        rule.onNodeWithText("Side-by-side view unavailable").assertIsDisplayed()
    }
}
