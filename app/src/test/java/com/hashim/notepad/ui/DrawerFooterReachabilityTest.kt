package com.hashim.notepad.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.Folder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Host-side regression coverage for the production expanded drawer footer.
 *
 * The host is deliberately smaller than the content list and receives native-style synthetic
 * status/navigation insets. Settings must remain a complete clickable row in the constrained
 * viewport, even when the flexible subjects/recent list has more content than it can show.
 */
abstract class DrawerFooterReachabilityBase {
    @get:Rule
    val rule = createComposeRule()

    private var composeRoot: View? = null
    private var settingsClicks = 0

    protected fun renderDrawer(widthDp: Int, heightDp: Int, rtl: Boolean) {
        settingsClicks = 0
        rule.setContent {
            composeRoot = LocalView.current
            CompositionLocalProvider(
                LocalDensity provides Density(2f, 1.3f),
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                    Box(Modifier.requiredSize(widthDp.dp, heightDp.dp)) {
                        AppSidebar(
                            screen = Screen.Notebooks,
                            onNavigate = {},
                            folders = testFolders,
                            folderCounts = testFolders.associate { it.id to 2 },
                            selectedFolderId = ALL_FOLDERS,
                            onSelectFolder = {},
                            onAddFolder = {},
                            recents = testRecents,
                            onOpenRecent = {},
                            onNew = {},
                            onImport = {},
                            onSettings = { settingsClicks++ },
                            collapsed = false,
                            onToggleCollapsed = {},
                            modifier = Modifier.fillMaxSize(),
                            expandedWidth = 300.dp,
                        )
                    }
                }
            }
        }
        rule.runOnIdle {
            val root = checkNotNull(composeRoot) { "AppSidebar did not expose its Compose root" }
            val density = root.resources.displayMetrics.density
            val insets = WindowInsetsCompat.Builder()
                .setInsets(
                    WindowInsetsCompat.Type.statusBars(),
                    Insets.of(0, (24 * density).toInt(), 0, 0),
                )
                .setInsets(
                    WindowInsetsCompat.Type.navigationBars(),
                    Insets.of(0, 0, 0, (24 * density).toInt()),
                )
                .build()
            ViewCompat.dispatchApplyWindowInsets(root, insets)
        }
        rule.waitForIdle()
    }

    protected fun assertSettingsReachable(viewportHeightDp: Int) {
        val settings = rule.onNode(
            hasText("Settings") and hasClickAction(),
            useUnmergedTree = false,
        )
        settings.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val bounds = settings.fetchSemanticsNode().boundsInRoot
        val expectedViewportBottomPx = viewportHeightDp * 2f
        assertTrue("Settings row must not be clipped at the top: $bounds", bounds.top >= -0.5f)
        assertTrue(
            "Settings row must be wholly inside the constrained viewport: bounds=$bounds viewportBottomPx=$expectedViewportBottomPx",
            bounds.bottom <= expectedViewportBottomPx + 0.5f,
        )
        assertTrue("Settings row must retain a 48dp hit target: $bounds", bounds.height >= 96f - 0.5f)
        settings.performClick()
        rule.runOnIdle { assertEquals("Settings click must reach the production callback", 1, settingsClicks) }
    }

    companion object {
        private val testFolders = (1..24).map { index ->
            Folder(
                id = "folder-$index",
                name = "Subject $index with a deliberately long name",
                color = null,
                sortOrder = index,
                createdAt = index.toLong(),
                updatedAt = index.toLong(),
            )
        }
        private val testRecents = (1..8).map { index ->
            SidebarRecent("recent-$index", "Recent notebook $index with a long title", index)
        }
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h752dp-long-port-xhdpi-nonav", application = android.app.Application::class)
class DrawerFooterReachabilityPhoneTest : DrawerFooterReachabilityBase() {
    @Test
    fun settingsStaysFullyReachableOnSmallRtlLargeFontPhone() {
        renderDrawer(widthDp = 360, heightDp = 752, rtl = true)
        assertSettingsReachable(viewportHeightDp = 752)
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w720dp-h360dp-long-land-xhdpi-nonav", application = android.app.Application::class)
class DrawerFooterReachabilityCompactLandscapeTest : DrawerFooterReachabilityBase() {
    @Test
    fun settingsStaysFullyReachableInCompactLandscape() {
        renderDrawer(widthDp = 720, heightDp = 360, rtl = true)
        assertSettingsReachable(viewportHeightDp = 360)
    }
}
