package com.hashim.notepad.ui.shots

import android.content.Context
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.pdf.PdfImporter
import com.hashim.notepad.ui.ThemeMode
import com.hashim.notepad.data.NotePadRepository
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private fun createReaderFixture() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val file = File(context.cacheDir, "reader-fixture.pdf")
    val document = PdfDocument()
    try {
        repeat(3) { index ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(612, 792, index + 1).create())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; color = android.graphics.Color.DKGRAY }
            page.canvas.drawText("Folio reader fixture", 56f, 88f, paint)
            paint.textSize = 18f
            page.canvas.drawText("Page ${index + 1} · Reading notes and highlights", 56f, 132f, paint)
            page.canvas.drawText("A calm page for navigation, search and marks.", 56f, 176f, paint)
            document.finishPage(page)
        }
        file.outputStream().use(document::writeTo)
    } finally {
        document.close()
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    PdfImporter(context, NotePadRepository.get(context)).importAsNotebook(uri, title = "Reader fixture")
}

/** The reader needs a real PDF; Robolectric has no native PdfDocument/PDFium, so these shots are skipped here and verified on device. */
private fun requireReaderFixture() {
    val created = runCatching { createReaderFixture() }
    org.junit.Assume.assumeTrue("Robolectric cannot create or render PDFs: ${created.exceptionOrNull()?.message}", created.isSuccess)
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class ReaderPhoneShots : RealAppShotsBase() {
    @Before fun importFixture() { requireReaderFixture() }

    @Test fun reader_phone_light() { rule.app(); rule.tap("Reader fixture"); capture("Reader_phone_light") }
    @Test fun reader_phone_dark() { rule.app(ThemeMode.DARK); rule.tap("Reader fixture"); capture("Reader_phone_dark") }
    @Test fun reader_pair_picker() {
        rule.app(); rule.tap("Reader fixture"); rule.tapDesc("More"); rule.tap("Open side by side"); capture("Reader_pair_picker_phone")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-ldrtl-" + Devices.PHONE, application = android.app.Application::class)
class ReaderRtlShots : RealAppShotsBase() {

    @Test fun reader_phone_rtl() { requireReaderFixture(); rule.app(); rule.tap("Reader fixture"); capture("Reader_phone_rtl") }
    @Test fun pages_overview_rtl() { rule.app(ThemeMode.DARK); rule.openPages("Cell Biology"); capture("Reader_pages_rtl_dark") }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = android.app.Application::class)
class ReaderTabletShots : RealAppShotsBase() {
    @Before fun importFixture() { requireReaderFixture() }

    @Test fun reader_tablet_light() { rule.app(); rule.tap("Reader fixture"); capture("Reader_tablet_light") }
    @Test fun reader_tablet_dark() { rule.app(ThemeMode.DARK); rule.tap("Reader fixture"); capture("Reader_tablet_dark") }
    @Test fun reader_split_tablet() {
        rule.app(); rule.tap("Reader fixture"); rule.tapDesc("More"); rule.tap("Open side by side"); rule.tap("Cell Biology"); capture("Reader_split_tablet")
    }
    @Test fun reader_sidebar_tablet() {
        rule.app(); rule.tap("Reader fixture"); rule.tapDesc("Contents"); capture("Reader_sidebar_tablet")
    }
}
