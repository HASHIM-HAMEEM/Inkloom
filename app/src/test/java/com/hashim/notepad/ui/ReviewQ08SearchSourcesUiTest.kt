package com.hashim.notepad.ui

import android.content.ContentValues
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.Asset
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.OcrWord
import com.hashim.notepad.data.PdfMark
import com.hashim.notepad.data.PdfMarkKind
import com.hashim.notepad.search.SearchFilter
import com.hashim.notepad.search.SearchSourcePolicy
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Q08 regression at the real repository -> SearchScreen seam.
 * The fixture is local-only, uses Android 15 Robolectric, and never exercises a mock hit list.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ08SearchSourcesUiTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var notebookId: String
    private lateinit var pageId: String
    private val databaseName = "review-q08-search-${UUID.randomUUID()}.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(databaseName)
        repo = NotePadRepository(context, databaseName)
        runBlocking {
            val asset = Asset("q08-asset", "pdf", "/tmp/q08-no-read.pdf", 1L, "q08-sha", 1, "q08.pdf")
            notebookId = repo.createPdfNotebook("Q08 PDF", asset, listOf(612f to 792f), null)
            pageId = repo.pages(notebookId).first().single().id
            repo.replaceOcrWords(
                pageId,
                listOf(OcrWord(pageId, 0, "shared-token", 10f, 10f, 100f, 30f, 98f)),
                "eng",
            )
            repo.savePdfMark(
                PdfMark(
                    id = "q08-mark",
                    notebookId = notebookId,
                    pageId = pageId,
                    kind = PdfMarkKind.HIGHLIGHT,
                    colorArgb = 0xffffcc00.toInt(),
                    quads = listOf(10f, 30f, 100f, 30f, 10f, 50f, 100f, 50f),
                    charStart = null,
                    charEnd = null,
                    text = "shared-token",
                    note = null,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
        }
    }

    @After
    fun tearDown() {
        repo.helper.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun pdfFilterIncludesOcrAndLocalMarkWithStableLabelsAndNativeNavigation() {
        val opened = mutableListOf<Triple<String, String, String>>()
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                SearchScreen(
                    repo = repo,
                    onBack = {},
                    onOpenPage = { notebook, page, query -> opened += Triple(notebook, page, query) },
                )
            }
        }

        rule.onNode(hasSetTextAction()).performTextInput("shared-token")
        waitForText("2 results in 1 notebook")
        rule.onNodeWithText("PDF", substring = false).performClick()
        rule.onNodeWithText("Page 1  ·  PDF OCR").assertIsDisplayed()
        rule.onNodeWithText("Page 1  ·  PDF mark").assertIsDisplayed()
        rule.onNodeWithText("Page 1  ·  PDF OCR").performClick()

        assertEquals(listOf(Triple(notebookId, pageId, "shared-token")), opened)
    }

    @Test
    fun allFilterRetainsArbitraryLegacySourceAndUsesRawFallbackLabel() {
        runBlocking {
            repo.helper.writableDatabase.insertOrThrow("recognition", null, ContentValues().apply {
                put("id", "q08-legacy")
                put("page_id", pageId)
                put("source", "legacy_import_v3")
                put("language", "eng")
                put("text", "legacy-token")
                put("updated_at", 2L)
            })
        }
        assertTrue(SearchFilter.All.accepts(com.hashim.notepad.data.SearchHit(pageId, notebookId, "Q08 PDF", 1, "legacy-token", "legacy_import_v3")))
        assertFalse(SearchFilter.Pdf.accepts(com.hashim.notepad.data.SearchHit(pageId, notebookId, "Q08 PDF", 1, "legacy-token", "legacy_import_v3")))
        assertEquals("legacy_import_v3", SearchSourcePolicy.label("legacy_import_v3"))

        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                SearchScreen(repo = repo, onBack = {}, onOpenPage = { _, _, _ -> })
            }
        }
        rule.onNode(hasSetTextAction()).performTextInput("legacy-token")
        waitForText("legacy_import_v3")
        rule.onNodeWithText("Page 1  ·  legacy_import_v3").assertIsDisplayed()
        rule.onAllNodes(hasText("PDF", substring = false)).assertCountEquals(0)
    }

    private fun waitForText(text: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
