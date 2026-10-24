package com.hashim.notepad.ui.shots

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.ui.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = Application::class)
class ModernAppearancePhoneShots : RealAppShotsBase() {
    @Test fun appearanceControlsAreReachableInLightMode() {
        rule.app()
        rule.tapDesc("Open navigation")
        rule.tap("Settings")
        rule.onNodeWithText("Appearance").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
        capture("Modern_appearance_light")
    }

    @Test fun appearanceControlsAreReachableInDarkMode() {
        rule.app(ThemeMode.DARK)
        rule.tapDesc("Open navigation")
        rule.tap("Settings")
        rule.onNodeWithText("Appearance").assertIsDisplayed()
        capture("Modern_appearance_dark")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w720dp-h1000dp-large-long-notround-port-xhdpi-keyshidden-nonav",
    application = Application::class,
)
class ModernMediumWindowShots : RealAppShotsBase() {
    @Test fun mediumWindowHasNavigationRatherThanAnInaccessibleSidebarGap() {
        rule.app()
        rule.onNodeWithContentDescription("Open navigation").assertIsDisplayed()
        capture("Modern_medium_library")
        rule.tapDesc("Open navigation")
        rule.onNodeWithText("Settings").assertIsDisplayed()
        rule.tap("Settings")
        rule.onNodeWithText("Sync & account").assertIsDisplayed()
    }
}
