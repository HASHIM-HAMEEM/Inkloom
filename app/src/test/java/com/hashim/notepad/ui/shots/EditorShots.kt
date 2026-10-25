package com.hashim.notepad.ui.shots

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.ui.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = Application::class)
class EditorPhoneShots : RealAppShotsBase() {
    @Test fun editor_phone_light() { rule.app(); rule.tap("Cell Biology"); capture("Editor_phone_light") }
    @Test fun editor_phone_dark() { rule.app(ThemeMode.DARK); rule.tap("Cell Biology"); capture("Editor_phone_dark") }
    @Test fun editor_phone_core_tools_are_reachable() {
        rule.app(); rule.tap("Cell Biology")
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Eraser", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.tapDesc("More tools")
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }
    @Test fun editor_phone_tool_dock_collapses_and_restores() {
        rule.app(); rule.tap("Cell Biology")
        rule.tapDesc("Minimize writing tools")
        check(rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            "whole writing dock should be removed while collapsed"
        }
        rule.onAllNodesWithContentDescription("Show writing tools", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Back", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Open pages and contents", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Open bookmarked pages", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Record lecture audio", useUnmergedTree = true).onFirst().assertIsDisplayed()
        capture("Editor_phone_tool_dock_collapsed")
        rule.tapDesc("Show writing tools")
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.tapDesc("More tools")
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
        capture("Editor_phone_tool_dock_restored")
    }
    @Test fun editor_pen_picker() {
        rule.app(); rule.tap("Cell Biology"); rule.tapDesc("Fountain"); capture("Editor_pen_picker")
    }
    @Test fun editor_brush_settings_have_labeled_shared_controls() {
        rule.app(); rule.tap("Cell Biology"); rule.tapDesc("Fountain")
        rule.onNodeWithText("Stroke width", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Opacity", useUnmergedTree = true).assertIsDisplayed()
        capture("Editor_brush_settings_labeled")
    }
    @Test fun editor_version_history_entry_is_reachable() {
        rule.app(); rule.tap("Cell Biology"); rule.tapDesc("More editor actions")
        rule.onNodeWithText("Recover from history", useUnmergedTree = true).assertIsDisplayed()
        rule.tap("Recover from history")
        rule.onNodeWithText("Ink recovery", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("No recoverable revisions yet.", useUnmergedTree = true).assertIsDisplayed()
        capture("Editor_ink_recovery")
    }
    @Test fun recording_quality_phone() {
        rule.app(); rule.tap("Cell Biology"); rule.tapDesc("Record lecture audio")
        capture("Audio_quality_phone")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE_SMALL, application = Application::class)
class EditorSmallPhoneShots : RealAppShotsBase() {
    @Test fun editor_small_phone_core_tools_are_reachable() {
        rule.app(); rule.tap("Cell Biology")
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Eraser", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.tapDesc("More tools")
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }
    @Test fun editor_small_phone_more_tools_keeps_secondary_actions_reachable() {
        rule.app(); rule.tap("Cell Biology"); rule.tapDesc("More tools")
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Ruler", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Laser pointer", useUnmergedTree = true).onFirst().assertIsDisplayed()
        capture("Editor_small_phone_more_tools")
    }

    @Test fun editor_small_phone_360dp_adaptive_wrap_keeps_primary_and_more_reachable() {
        rule.app(); rule.tap("Cell Biology")
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Eraser", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Lasso", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("More tools", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.tapDesc("More tools")
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Ruler", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Laser pointer", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h740dp-normal-long-notround-port-xhdpi-keyshidden-nonav", application = Application::class)
class EditorTinyPhoneShots : RealAppShotsBase() {
    @Test fun editor_tiny_phone_320dp_adaptive_wrap_keeps_primary_and_more_reachable() {
        rule.app(); rule.tap("Cell Biology")
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Eraser", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Lasso", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("More tools", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.tapDesc("More tools")
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Ruler", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Laser pointer", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-w411dp-h891dp-normal-long-notround-port-420dpi-keyshidden-nonav", application = Application::class)
class EditorRtlShots : RealAppShotsBase() {
    @Test fun editor_phone_rtl() {
        rule.app(); rule.tap("Cell Biology")
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Eraser", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Lasso", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("More tools", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.tapDesc("More tools")
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Ruler", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Laser pointer", useUnmergedTree = true).onFirst().assertIsDisplayed()
        capture("Editor_phone_rtl")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-normal-long-notround-land-420dpi-keyshidden-nonav", application = Application::class)
class EditorLandscapeShots : RealAppShotsBase() {
    @Test fun editor_phone_landscape() {
        rule.app()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Cell Biology"))
        rule.tap("Cell Biology"); capture("Editor_phone_landscape")
    }
    @Test fun editor_landscape_tool_dock_restore_is_reachable() {
        rule.app()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Cell Biology"))
        rule.tap("Cell Biology")
        rule.tapDesc("Minimize writing tools")
        rule.onAllNodesWithContentDescription("Show writing tools", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.tapDesc("Show writing tools")
        rule.onAllNodesWithContentDescription("Eraser", useUnmergedTree = true).onFirst().assertIsDisplayed()
        capture("Editor_landscape_tool_dock_restored")
    }
    @Test fun recording_quality_landscape() {
        rule.app()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Cell Biology"))
        rule.tap("Cell Biology"); rule.tapDesc("Record lecture audio")
        capture("Audio_quality_landscape")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = Application::class)
class EditorTabletShots : RealAppShotsBase() {
    private fun awaitTools() {
        rule.waitUntil(timeoutMillis = 15_000) {
            rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }
    @Test fun editor_tablet_light() { rule.app(); rule.tap("Cell Biology"); awaitTools(); capture("Editor_tablet_light") }
    @Test fun editor_tablet_dark() { rule.app(ThemeMode.DARK); rule.tap("Cell Biology"); awaitTools(); capture("Editor_tablet_dark") }
    @Test fun editor_tablet_core_tools_are_displayed() {
        rule.app(); rule.tap("Cell Biology")
        awaitTools()
        rule.onAllNodesWithContentDescription("Drag toolbar", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Eraser", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }
    @Test fun editor_tablet_tool_dock_collapses_without_losing_header_routes() {
        rule.app(); rule.tap("Cell Biology"); awaitTools()
        rule.tapDesc("Minimize writing tools")
        check(rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
            "whole writing dock should be removed while collapsed"
        }
        rule.onAllNodesWithContentDescription("Show writing tools", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Back", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Record lecture audio", useUnmergedTree = true).onFirst().assertIsDisplayed()
        capture("Editor_tablet_tool_dock_collapsed")
        rule.tapDesc("Show writing tools")
        awaitTools()
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }
    @Test fun recording_quality_tablet() {
        rule.app(); rule.tap("Cell Biology"); awaitTools(); rule.tapDesc("Record lecture audio")
        capture("Audio_quality_tablet")
    }
}


@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = Application::class)
class EditorLargeTextShots : RealAppShotsBase() {
    @Test fun editor_phone_large_text_keeps_title_and_tools_reachable() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        resources.configuration.fontScale = 1.3f
        resources.updateConfiguration(resources.configuration, resources.displayMetrics)
        rule.app(); rule.tap("Cell Biology")
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("More editor actions", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.tapDesc("More tools")
        rule.onAllNodesWithContentDescription("Text", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Ruler", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Laser pointer", useUnmergedTree = true).onFirst().assertIsDisplayed()
        capture("Editor_phone_large_text")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-normal-long-notround-port-420dpi-keysexposed-nonav", application = Application::class)
class EditorKeyboardInsetsShots : RealAppShotsBase() {
    @Test fun editor_keyboard_insets_keep_header_and_core_tools_visible() {
        rule.app(); rule.tap("Cell Biology")
        rule.onAllNodesWithContentDescription("Back", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Eraser", useUnmergedTree = true).onFirst().assertIsDisplayed()
        capture("Editor_phone_keyboard_insets")
    }
    @Test fun editor_keyboard_insets_keep_collapsed_restore_reachable() {
        rule.app(); rule.tap("Cell Biology")
        rule.tapDesc("Minimize writing tools")
        rule.onAllNodesWithContentDescription("Show writing tools", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.tapDesc("Show writing tools")
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = Application::class)
class EditorPaperShots : RealAppShotsBase() {
    @Test fun editor_phone_paper() {
        rule.app(ThemeMode.SEPIA); rule.tap("Cell Biology")
        rule.onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).onFirst().assertIsDisplayed()
        capture("Editor_phone_paper")
    }
}
