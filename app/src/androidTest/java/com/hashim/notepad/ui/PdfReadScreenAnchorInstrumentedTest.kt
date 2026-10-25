package com.hashim.notepad.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Production PdfReadScreen + real SQLite repository regression for Q18.
 * The serial integrator should run this on the Android 15/native QA fixture; this source is not
 * evidence that an emulator or Gradle task has already executed.
 */
@RunWith(AndroidJUnit4::class)
class PdfReadScreenAnchorInstrumentedTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var repo: NotePadRepository
    private lateinit var notebookId: String
    private var databaseName = "q18-reader-anchor-${System.nanoTime()}.db"

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(databaseName)
        repo = NotePadRepository(context, databaseName)
        runBlocking {
            notebookId = repo.createNotebook("Q18 reader anchors", null)
            repeat(5) {
                // The real screen accepts PDF rows with no asset in this fixture; PagePreview keeps
                // the native page surface while no private PDF bytes are needed for this state test.
                repo.addPage(
                    notebookId = notebookId,
                    kind = PageKind.PDF,
                    widthPt = 612f,
                    heightPt = 792f,
                )
            }
        }
    }

    @After
    fun tearDown() {
        repo.helper.close()
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(databaseName)
    }

    @Test
    fun rotationAndNonCurrentMetadataKeepTheNavigatedPageVisible() {
        val pages = runBlocking { repo.pages(notebookId).first() }
        assertTrue("fixture must contain multiple pages", pages.size >= 4)
        val start = pages[0]
        val current = pages[3]
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                PdfReadScreen(
                    repo = repo,
                    notebookId = notebookId,
                    startPageId = start.id,
                    onBack = {},
                    onWrite = {},
                )
            }
        }
        rule.waitForIdle()

        val reader = rule.onNodeWithTag("pdf-read-list")
        reader.performScrollToNode(hasTestTag("pdf-read-page-${current.id}"))
        rule.onNodeWithTag("pdf-read-page-${current.id}").assertIsDisplayed()

        // This is the same production repository mutation used by the reader menu.
        runBlocking { repo.setPageRotation(current.id, 90) }
        rule.waitForIdle()
        rule.onNodeWithTag("pdf-read-page-${current.id}").assertIsDisplayed()

        // A non-current row also emits a new Page object list; it must not reset the anchor.
        runBlocking { repo.setPageBookmarked(start.id, true) }
        rule.waitForIdle()
        rule.onNodeWithTag("pdf-read-page-${current.id}").assertIsDisplayed()
    }

    @Test
    fun reorderingRetainsTheCurrentPageIdentity() {
        val pages = runBlocking { repo.pages(notebookId).first() }
        val start = pages[0]
        val current = pages[3]
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                PdfReadScreen(
                    repo = repo,
                    notebookId = notebookId,
                    startPageId = start.id,
                    onBack = {},
                    onWrite = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("pdf-read-list")
            .performScrollToNode(hasTestTag("pdf-read-page-${current.id}"))
        rule.onNodeWithTag("pdf-read-page-${current.id}").assertIsDisplayed()

        runBlocking { repo.movePage(current.id, 0) }
        rule.waitForIdle()
        rule.onNodeWithTag("pdf-read-page-${current.id}").assertIsDisplayed()
    }
}
