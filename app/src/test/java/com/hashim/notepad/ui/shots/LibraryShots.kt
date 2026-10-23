package com.hashim.notepad.ui.shots

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.hashim.notepad.ui.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Focused visual review states for the redesigned library track. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class LibraryPhoneShots : RealAppShotsBase() {
    @Test fun library_light() { rule.app(); capture("Library_phone_light") }

    @Test fun library_dark() { rule.app(ThemeMode.DARK); capture("Library_phone_dark") }

    @Test fun library_list() {
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("notepad", 0)
            .edit().putString("library_view", "LIST").commit()
        rule.app(); capture("Library_phone_list")
    }

    @Test fun notebook_actions() {
        rule.app(); rule.tapDesc("More for Cell Biology"); capture("Library_phone_notebook_actions")
    }

    @Test fun notebook_actions_keep_core_library_operations() {
        rule.app(); rule.tapDesc("More for Cell Biology")
        rule.onAllNodesWithText("Browse pages", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithText("Move to subject", useUnmergedTree = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithText("Delete notebook", useUnmergedTree = true).onFirst().performScrollTo().assertIsDisplayed()
    }

    @Test fun new_notebook_sheet() {
        rule.app(); rule.tapDesc("New notebook"); capture("Library_phone_new_notebook_sheet")
    }

    @Test fun large_font() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        resources.configuration.fontScale = 1.3f
        resources.updateConfiguration(resources.configuration, resources.displayMetrics)
        rule.app(); capture("Library_phone_large_font")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-" + Devices.PHONE, application = android.app.Application::class)
class LibraryPhoneRtlShots : RealAppShotsBase() {
    @Test fun library_rtl() { rule.app(); capture("Library_phone_rtl") }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE_SMALL, application = android.app.Application::class)
class LibrarySmallPhoneShots : RealAppShotsBase() {
    @Test fun library_small() { rule.app(); capture("Library_small_phone_light") }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = android.app.Application::class)
class LibraryTabletShots : RealAppShotsBase() {
    @Test fun library_light() { rule.app(); capture("Library_tablet_light") }

    @Test fun library_dark() { rule.app(ThemeMode.DARK); capture("Library_tablet_dark") }

    @Test fun library_list() {
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("notepad", 0)
            .edit().putString("library_view", "LIST").commit()
        rule.app(); capture("Library_tablet_list")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-" + Devices.TABLET, application = android.app.Application::class)
class LibraryTabletRtlShots : RealAppShotsBase() {
    @Test fun library_rtl() { rule.app(); capture("Library_tablet_rtl") }
}
