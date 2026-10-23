package com.hashim.notepad.ui.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.hashim.notepad.ui.NotePadTheme
import com.hashim.notepad.ui.ThemeMode

/**
 * Window profiles used for design review screenshots. Each test class pins one with
 * `@Config(qualifiers = ...)`; the PNGs land in app/build/shots/<name>.png.
 */
object Devices {
    /** Typical modern phone (Pixel 8 / Galaxy S24 class). */
    const val PHONE = "w411dp-h891dp-normal-long-notround-port-420dpi-keyshidden-nonav"
    /** Small phone: catches overflow and cramped rows. */
    const val PHONE_SMALL = "w360dp-h740dp-normal-long-notround-port-xhdpi-keyshidden-nonav"
    /** 11-inch tablet in landscape (Galaxy Tab S9 / Xiaomi Pad class). */
    const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi-keyshidden-nonav"
    /** Tablet portrait / unfolded foldable. */
    const val TABLET_PORTRAIT = "w800dp-h1280dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
}

/** Renders [content] inside the real app theme and writes build/shots/[name].png. */
fun ComposeContentTestRule.shoot(name: String, mode: ThemeMode = ThemeMode.LIGHT, content: @Composable () -> Unit) {
    setContent {
        NotePadTheme(mode, dynamic = false) {
            Box(Modifier.fillMaxSize().background(NotePadTheme.tokens.bg)) { content() }
        }
    }
    waitForIdle()
    onRoot().captureRoboImage("build/shots/$name.png")
}
