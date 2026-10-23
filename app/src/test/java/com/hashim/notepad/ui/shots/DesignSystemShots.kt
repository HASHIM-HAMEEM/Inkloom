package com.hashim.notepad.ui.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.hashim.notepad.ui.NotePadTheme
import com.hashim.notepad.ui.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class DesignSystemShots {
    @get:Rule val rule = createComposeRule()

    @Test fun controls_light() = rule.shoot("ds/controls_light", ThemeMode.LIGHT) { GalleryControls() }
    @Test fun controls_dark() = rule.shoot("ds/controls_dark", ThemeMode.DARK) { GalleryControls() }
    @Test fun controls_paper() = rule.shoot("ds/controls_paper", ThemeMode.SEPIA) { GalleryControls() }
    @Test fun lists_light() = rule.shoot("ds/lists_light", ThemeMode.LIGHT) { GalleryLists() }
    @Test fun lists_dark() = rule.shoot("ds/lists_dark", ThemeMode.DARK) { GalleryLists() }
    @Test fun icons_light() = rule.shoot("ds/icons_light", ThemeMode.LIGHT) { GalleryIconsAndEmpty() }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun dialog_light() {
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, false) {
                Box(Modifier.fillMaxSize().background(NotePadTheme.tokens.bg)) { GalleryDialog() }
            }
        }
        rule.waitForIdle()
        captureScreenRoboImage("build/shots/ds/dialog_light.png")
    }
}
