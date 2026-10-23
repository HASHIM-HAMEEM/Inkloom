package com.hashim.notepad.ui

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NeutralAccentPreferenceTest {
    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test fun previousWallpaperAccentIsTurnedOffForTheNeutralUpdate() {
        val ctx = context()
        ctx.getSharedPreferences("notepad", 0).edit().clear().putBoolean("dynamic", true).commit()
        assertFalse(Settings.useDynamicColor(ctx))
    }

    @Test fun explicitLaterWallpaperColourChoiceIsPreserved() {
        val ctx = context()
        ctx.getSharedPreferences("notepad", 0).edit().clear().commit()
        assertFalse(Settings.useDynamicColor(ctx))
        Settings.setUseDynamicColor(ctx, true)
        assertTrue(Settings.useDynamicColor(ctx))
        assertTrue(Settings.useDynamicColor(ctx))
    }

    @Test fun theChosenLightDarkOrPaperThemeIsNotReset() {
        val ctx = context()
        ctx.getSharedPreferences("notepad", 0).edit().clear()
            .putString("theme", "DARK").putBoolean("dynamic", true).commit()
        assertFalse(Settings.useDynamicColor(ctx))
        assertEquals(ThemeMode.DARK, Settings.themeMode(ctx))
    }
}
