package com.hashim.notepad.ui.shots

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.ui.NotePadApp
import com.hashim.notepad.ui.NotePadTheme
import com.hashim.notepad.ui.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Native-window regression coverage for the phone Library top inset.
 *
 * These tests deliberately dispatch insets through the real ComposeView and render NotePadApp with
 * the SQLite seed. They should be RED on the pre-fix double-inset implementation: the Library
 * heading is one status-bar inset too low. No test fixture consumes or otherwise simulates the
 * production fix.
 */
abstract class LibraryMobileTopRegressionBase : RealAppShotsBase() {
    private var nativeRoot: View? = null
    private var hostActivity: Activity? = null

    protected fun ComposeContentTestRule.appWithNativeInsets(
        statusTopDp: Int = 32,
        navigationBottomDp: Int = 24,
        cutoutTopDp: Int = 0,
    ): Int {
        setContent {
            nativeRoot = LocalView.current
            hostActivity = LocalContext.current.findActivity()
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                NotePadApp(
                    initialPdf = null,
                    initialAuthCallback = null,
                    themeMode = ThemeMode.LIGHT,
                    dynamicColor = false,
                    onThemeChange = {},
                    onDynamicChange = {},
                )
            }
        }
        settle()
        val safeTopDp = maxOf(statusTopDp, cutoutTopDp)
        runOnIdle {
            val root = checkNotNull(nativeRoot) { "NotePadApp did not expose its native ComposeView" }
            hostActivity?.window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
            val density = root.resources.displayMetrics.density
            val statusTopPx = (statusTopDp * density).toInt()
            val navigationBottomPx = (navigationBottomDp * density).toInt()
            val cutoutTopPx = (cutoutTopDp * density).toInt()
            val insets = WindowInsetsCompat.Builder()
                .setInsets(
                    WindowInsetsCompat.Type.statusBars(),
                    Insets.of(0, statusTopPx, 0, 0),
                )
                .setInsets(
                    WindowInsetsCompat.Type.navigationBars(),
                    Insets.of(0, 0, 0, navigationBottomPx),
                )
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(0, cutoutTopPx, 0, 0),
                )
                .build()
            ViewCompat.dispatchApplyWindowInsets(root, insets)
        }
        waitForIdle()
        return safeTopDp
    }

    protected fun ComposeContentTestRule.assertLibraryTitleAtSingleSafeTop(safeTopDp: Int) {
        val node = onNode(
            hasText("Library") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
            useUnmergedTree = true,
        )
        val bounds = node.fetchSemanticsNode().boundsInRoot
        val density = checkNotNull(nativeRoot).resources.displayMetrics.density
        val expectedTop = (safeTopDp + LIBRARY_GRID_AND_HEADER_TOP_DP) * density
        println("MobileTopMetrics safeTopDp=$safeTopDp density=$density titleTopPx=${bounds.top} expectedPx=$expectedTop")
        assertEquals(
            "Library heading must start at one native safe top plus grid 4dp and LargeHeader 12dp; bounds=$bounds",
            expectedTop,
            bounds.top,
            2.0f,
        )
    }

    @OptIn(ExperimentalRoborazziApi::class)
    protected fun captureMobileTop(name: String) {
        captureScreenRoboImage("build/shots/mobiletop/$name.png")
    }

    protected fun emptyLibrary() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = NotePadRepository.get(context)
        runBlocking {
            repo.notebooks().first().forEach { repo.deleteNotebook(it.id) }
        }
    }

    protected fun ComposeContentTestRule.clickableText(text: String) {
        waitUntil(20_000) {
            onAllNodes(hasText(text) and hasClickAction())
                .fetchSemanticsNodes().isNotEmpty()
        }
        onAllNodes(hasText(text) and hasClickAction()).onFirst().performClick()
        settle()
    }

    private fun Context.findActivity(): Activity? {
        var current: Context = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return current as? Activity
    }

    companion object {
        private const val LIBRARY_GRID_AND_HEADER_TOP_DP = 16
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class LibraryMobileTopPhoneRegressionShots : LibraryMobileTopRegressionBase() {
    @Test
    fun populatedGridTitleUsesOneNativeStatusInset() {
        val safeTopDp = rule.appWithNativeInsets()
        rule.assertLibraryTitleAtSingleSafeTop(safeTopDp)
        rule.onNodeWithText("All notebooks", useUnmergedTree = true).assertIsDisplayed()
        captureMobileTop("phone411_grid_normal_insets")
    }

    @Test
    fun populatedGridTitleUsesTallDisplayCutoutSafeTop() {
        val safeTopDp = rule.appWithNativeInsets(cutoutTopDp = 64)
        rule.assertLibraryTitleAtSingleSafeTop(safeTopDp)
        rule.onNodeWithText("All notebooks", useUnmergedTree = true).assertIsDisplayed()
        captureMobileTop("phone411_grid_tall_cutout")
    }

    @Test
    fun emptyLibraryTitleAndEmptyStateRemainReachable() {
        emptyLibrary()
        val safeTopDp = rule.appWithNativeInsets()
        rule.assertLibraryTitleAtSingleSafeTop(safeTopDp)
        rule.onNodeWithText("Your library is empty", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("New notebook", useUnmergedTree = true).assertIsDisplayed()
        captureMobileTop("phone411_empty_normal_insets")
    }

    @Test
    fun menuSearchFabAndNotebookListRemainReachable() {
        rule.appWithNativeInsets()

        rule.tapDesc("Open navigation")
        rule.onNodeWithText("Settings", useUnmergedTree = true).assertIsDisplayed()
        rule.clickableText("Library")

        rule.tap("Search notes, PDFs and handwriting")
        // Phone search uses a query field/back control, not the tablet-only Search heading.
        rule.waitUntil(20_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasSetTextAction()).onFirst().assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
        rule.tapDesc("Back")

        rule.onNodeWithText("Cell Biology", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        rule.onNode(
            hasText("Library") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        rule.tapDesc("New notebook")
        rule.onNodeWithText("Add to library", useUnmergedTree = true).assertIsDisplayed()
        captureMobileTop("phone411_interactions_after_insets")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE_SMALL, application = android.app.Application::class)
class LibraryMobileTopSmallPhoneRegressionShots : LibraryMobileTopRegressionBase() {
    @Test
    fun populatedListAt360dpKeepsSingleInsetTitleAndRowsReachable() {
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("notepad", 0)
            .edit().putString("library_view", "LIST").commit()
        val safeTopDp = rule.appWithNativeInsets()
        rule.assertLibraryTitleAtSingleSafeTop(safeTopDp)
        rule.onNodeWithText("Cell Biology", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        assertTrue(
            "The phone list must expose the seeded notebook after title/layout measurement",
            rule.onAllNodesWithText("Cell Biology", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
        )
        captureMobileTop("phone360_list_normal_insets")
    }
}
