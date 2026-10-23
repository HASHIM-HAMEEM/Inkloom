package com.hashim.notepad.ui.shots

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.ui.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real NotePadApp library review shot for the soft paper theme, not a mock chrome sample. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class PaperLibraryShots : RealAppShotsBase() {
    @Test fun library_paper_phone() {
        rule.app(ThemeMode.SEPIA)
        capture("Library_phone_paper")
    }
}
