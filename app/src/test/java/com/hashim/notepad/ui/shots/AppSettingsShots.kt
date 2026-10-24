package com.hashim.notepad.ui.shots

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.ui.AppSettingsScreen
import com.hashim.notepad.ui.NotePadTheme
import com.hashim.notepad.ui.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun ComposeContentTestRule.settingsShot(name: String, mode: ThemeMode = ThemeMode.LIGHT) {
    shoot("settings/$name", mode) {
        AppSettingsScreen(
            themeMode = mode,
            dynamicColor = false,
            onThemeChange = {},
            onDynamicChange = {},
            onAccount = {},
            onBack = {},
        )
    }
}

private fun ComposeContentTestRule.settingsForCallbacks(
    initialMode: ThemeMode = ThemeMode.LIGHT,
    onAccountOpened: () -> Unit,
    onThemeSelected: (ThemeMode) -> Unit,
) {
    setContent {
        var mode by remember { mutableStateOf(initialMode) }
        var dynamic by remember { mutableStateOf(false) }
        NotePadTheme(mode, dynamic) {
            AppSettingsScreen(
                themeMode = mode,
                dynamicColor = dynamic,
                onThemeChange = {
                    mode = it
                    onThemeSelected(it)
                },
                onDynamicChange = { dynamic = it },
                onAccount = onAccountOpened,
                onBack = {},
            )
        }
    }
    waitForIdle()
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class AppSettingsPhoneShots {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun settings_light() = rule.settingsShot("phone_light")

    @Test fun settings_dark() = rule.settingsShot("phone_dark", ThemeMode.DARK)

    @Test fun selecting_theme_calls_callback() {
        var selected: ThemeMode? = null
        rule.settingsForCallbacks(
            onAccountOpened = {},
            onThemeSelected = { selected = it },
        )

        rule.onNodeWithText("Dark", useUnmergedTree = true).performClick()
        rule.waitForIdle()

        assertEquals(ThemeMode.DARK, selected)
    }

    @Test fun sync_account_action_calls_callback() {
        var opened = false
        rule.settingsForCallbacks(
            onAccountOpened = { opened = true },
            onThemeSelected = {},
        )

        rule.onNodeWithText("Sync & account", useUnmergedTree = true).performClick()
        assertTrue(opened)
    }

    @Test fun settings_large_font() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        resources.configuration.fontScale = 1.3f
        resources.updateConfiguration(resources.configuration, resources.displayMetrics)
        rule.settingsShot("phone_large_font")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = android.app.Application::class)
class AppSettingsTabletShots {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun settings_paper_tablet() = rule.settingsShot("tablet_paper", ThemeMode.SEPIA)
}
