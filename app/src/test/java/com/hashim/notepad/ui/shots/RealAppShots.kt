package com.hashim.notepad.ui.shots

import android.content.Context
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.WorkManagerTestInitHelper
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.ui.InkRuntime
import com.hashim.notepad.ui.NotePadApp
import com.hashim.notepad.ui.NotePadTheme
import com.hashim.notepad.ui.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of the REAL app (NotePadApp + the real SQLite repository), seeded with sample
 * notebooks. Unlike the design-system gallery these exercise the production screens, so a
 * layout regression in NotebooksScreen/PagesScreen/SearchScreen/AccountScreen shows up here.
 *
 * Pages only contain typed text: ink strokes need the native androidx.ink renderer, which is
 * not available on the host JVM.
 */
object RealAppSeed {
    fun resetRepository() {
        NotePadRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }

    fun seed(context: Context) = runBlocking {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        InkRuntime.surfaceEnabled = false
        resetRepository()
        context.deleteDatabase("notepad.db")
        context.getSharedPreferences("notepad", 0).edit().clear().commit()
        val repo = NotePadRepository.get(context)
        val science = repo.createFolder("Science", "#2F7E7A")
        val studio = repo.createFolder("Studio", "#C2532B")
        repo.createFolder("Personal", "#6D5BB0")
        suspend fun book(title: String, cover: String, folder: String?, kind: PageKind, pages: List<String>) {
            val id = repo.createNotebook(title, cover, folder)
            pages.forEach { text ->
                val pageId = repo.addPage(id, kind)
                repo.addTextBlock(pageId, 56f, 72f, 480f, text, fontSizePt = 18f)
                repo.saveRecognition(pageId, "text", "en", text)
                if (title == "Cell Biology") repo.saveRecognition(pageId, "ink", "en", "margin note: ATP yield per glucose is about 30")
            }
        }
        book(
            "Linear Algebra", "#F1EFE6", science, PageKind.GRID,
            listOf("Eigenvalues\nAv = λv\ndet(A − λI) = 0", "Orthogonality\nGram–Schmidt process", "SVD\nA = UΣVᵀ"),
        )
        book(
            "Design research", "#FBF6E9", studio, PageKind.DOTS,
            listOf("Interview themes\n1. Paper feel matters\n2. Fewer modes\n3. Fast page jumps", "Sketch ideas"),
        )
        val personal = repo.folders().first().first { it.name == "Personal" }.id
        book("Reading list", "#FFFFFF", personal, PageKind.BLANK, listOf("Books for autumn\n— The Design of Everyday Things\n— Make It Stick"))
        book("Weekly planning", "#E8F0F2", null, PageKind.CORNELL, listOf("Week 43\nMon: lab report\nWed: design crit\nFri: exam prep"))
        book("Thesis outline", "#FBF6E9", null, PageKind.LINED, listOf("Chapter 1 — Introduction\nResearch question\nMethod overview"))
        book(
            "Cell Biology", "#FFFFFF", science, PageKind.LINED,
            listOf(
                "Mitochondria\n• ATP synthesis\n• Inner membrane folds (cristae)\n• Own circular DNA",
                "Cell cycle\nG1 → S → G2 → M\nCheckpoints guard each step",
                "Membrane transport\nPassive vs active\nNa⁺/K⁺ pump uses ATP",
            ),
        )
        repo
    }
}

abstract class RealAppShotsBase {
    @get:Rule val rule = createComposeRule()

    @Before fun seed() {
        RealAppSeed.seed(ApplicationProvider.getApplicationContext())
    }

    protected fun ComposeContentTestRule.app(mode: ThemeMode = ThemeMode.LIGHT) {
        setContent {
            NotePadTheme(mode, dynamic = false) {
                NotePadApp(
                    initialPdf = null,
                    initialAuthCallback = null,
                    themeMode = mode,
                    dynamicColor = false,
                    onThemeChange = {},
                    onDynamicChange = {},
                )
            }
        }
        settle()
    }

    protected fun ComposeContentTestRule.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(1_500)
        waitForIdle()
    }

    protected fun ComposeContentTestRule.tap(text: String) {
        waitUntil(timeoutMillis = 20_000) {
            onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        onAllNodesWithText(text, useUnmergedTree = true).onFirst().performClick()
        if (text == "Cell Biology") {
            waitUntil(timeoutMillis = 20_000) {
                onAllNodesWithContentDescription("Fountain", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        settle()
    }

    protected fun ComposeContentTestRule.tapDesc(description: String) {
        waitUntil(timeoutMillis = 20_000) {
            onAllNodesWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        onAllNodesWithContentDescription(description, useUnmergedTree = true).onFirst().performClick()
        settle()
    }

    protected fun ComposeContentTestRule.typeQuery(text: String) {
        onAllNodes(hasSetTextAction()).onFirst().performTextInput(text)
        repeat(12) { mainClock.advanceTimeBy(250); Thread.sleep(80); waitForIdle() }
        settle()
    }

    protected fun ComposeContentTestRule.openPages(title: String) {
        tapDesc("More for $title"); tap("Browse pages")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    protected fun safeMode(block: () -> Unit) {
        com.hashim.notepad.CrashLoopGuard.setStatusForTest(com.hashim.notepad.CrashLoopGuard.Status(safeMode = true, autoSyncPaused = true))
        try { block() } finally { com.hashim.notepad.CrashLoopGuard.setStatusForTest(com.hashim.notepad.CrashLoopGuard.Status()) }
    }
    protected fun capture(name: String) = captureScreenRoboImage("build/shots/real/$name.png")
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class RealPhoneShots : RealAppShotsBase() {
    @Test fun library_light() { rule.app(); capture("phone_library_light") }
    @Test fun library_safe_mode() = safeMode { rule.app(); capture("phone_library_safe_mode") }
    @Test fun library_dark() { rule.app(ThemeMode.DARK); capture("phone_library_dark") }
    @Test fun library_list() {
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("notepad", 0).edit().putString("library_view", "LIST").commit()
        rule.app(); capture("phone_library_list")
    }
    @Test fun editor_light() { rule.app(); rule.tap("Cell Biology"); capture("phone_editor_light") }
    @Test fun editor_dark() { rule.app(ThemeMode.DARK); rule.tap("Cell Biology"); capture("phone_editor_dark") }
    @Test fun pages_light() { rule.app(); rule.openPages("Cell Biology"); capture("phone_pages_light") }
    @Test fun search_light() { rule.app(); rule.tap("Search notes, PDFs and handwriting"); capture("phone_search_light") }
    @Test fun search_results() { rule.app(); rule.tap("Search notes, PDFs and handwriting"); rule.typeQuery("ATP"); capture("phone_search_results") }
    @Test fun sync_light() { rule.app(); rule.tapDesc("Open navigation"); rule.tap("Settings"); rule.tap("Sync & account"); capture("phone_sync_light") }
    @Test fun notebook_actions() { rule.app(); rule.tapDesc("More for Cell Biology"); capture("phone_notebook_actions") }
    @Test fun new_sheet() { rule.app(); rule.tapDesc("New notebook"); capture("phone_new_sheet") }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE_SMALL, application = android.app.Application::class)
class RealSmallPhoneShots : RealAppShotsBase() {
    @Test fun library_small() { rule.app(); capture("small_library_light") }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = android.app.Application::class)
class RealTabletShots : RealAppShotsBase() {
    @Test fun library_light() { rule.app(); capture("tablet_library_light") }
    @Test fun library_safe_mode() = safeMode { rule.app(); capture("tablet_library_safe_mode") }
    @Test fun library_dark() { rule.app(ThemeMode.DARK); capture("tablet_library_dark") }
    @Test fun library_list() {
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("notepad", 0).edit().putString("library_view", "LIST").commit()
        rule.app(); capture("tablet_library_list")
    }
    @Test fun editor_light() { rule.app(); rule.tap("Cell Biology"); capture("tablet_editor_light") }
    @Test fun pages_light() { rule.app(); rule.openPages("Cell Biology"); capture("tablet_pages_light") }
    @Test fun search_light() { rule.app(); rule.tap("Search everything"); capture("tablet_search_light") }
    @Test fun search_results() { rule.app(); rule.tap("Search everything"); rule.typeQuery("ATP"); capture("tablet_search_results") }
    @Test fun sync_light() { rule.app(); rule.tap("Settings"); rule.tap("Sync & account"); capture("tablet_sync_light") }
}
