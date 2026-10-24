package com.hashim.notepad.ui.shots

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.ui.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class ShellPhoneShots : RealAppShotsBase() {
    @Before
    fun seedArabic() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = NotePadRepository.get(context)
        val notebook = repo.createNotebook("Arabic reading", "#FBF6E9", null)
        val page = repo.addPage(notebook, PageKind.LINED)
        val text = "مُحَمَّــــد يكتب بالعَرَبِيَّة"
        repo.addTextBlock(page, 56f, 72f, 480f, text, fontSizePt = 18f)
        repo.saveRecognition(page, "text", "ar", text)
    }

    @Test fun drawer_light() { rule.app(); rule.tapDesc("Open navigation"); capture("Shell_phone_drawer_light") }

    @Test fun drawer_dark() { rule.app(ThemeMode.DARK); rule.tapDesc("Open navigation"); capture("Shell_phone_drawer_dark") }

    @Test fun drawer_rtl() {
        RuntimeEnvironment.setQualifiers("+ar-ldrtl-${Devices.PHONE}")
        rule.app(); rule.tapDesc("Open navigation"); capture("Shell_phone_drawer_rtl")
    }

    @Test fun search_arabic_highlight() {
        rule.app(); rule.tap("Search notes, PDFs and handwriting"); rule.typeQuery("محمد"); capture("Shell_search_arabic_highlight")
    }

    @Test fun account_dark_rtl() {
        RuntimeEnvironment.setQualifiers("+ar-ldrtl-${Devices.PHONE}")
        rule.app(ThemeMode.DARK); rule.tapDesc("Open navigation"); rule.tap("Settings"); rule.tap("Sync & account"); capture("Shell_account_dark_rtl")
    }

    @Test fun sheet() { rule.app(); rule.tapDesc("New notebook"); capture("Shell_sheet") }

    @Test fun dialog() {
        rule.app(); rule.tapDesc("More for Cell Biology"); rule.tap("Delete notebook"); capture("Shell_dialog")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = android.app.Application::class)
class ShellTabletShots : RealAppShotsBase() {
    @Test fun sidebar_sync_indicator() { rule.app(); capture("Shell_tablet_sidebar_sync") }
}
