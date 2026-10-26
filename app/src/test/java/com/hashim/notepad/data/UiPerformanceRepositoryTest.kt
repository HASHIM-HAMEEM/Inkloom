package com.hashim.notepad.data

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.search.SearchFilter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class UiPerformanceRepositoryTest {
    private fun withRepo(block: suspend (NotePadRepository) -> Unit) = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "ui-performance-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, name)
        try { block(repo) } finally { repo.helper.close(); context.deleteDatabase(name) }
    }

    @Test fun pdfFilterFindsMatchesBeyondGlobalCapWithoutRescanning() = withRepo { repo ->
        val notebook = repo.createNotebook("Search fixture", null)
        val page = repo.addPage(notebook, PageKind.PDF)
        repeat(120) { i ->
            repo.helper.writableDatabase.insertOrThrow("recognition", null, ContentValues().apply {
                put("id", "text-$i"); put("page_id", page); put("source", "text")
                put("language", "en"); put("text", "sharedterm typed $i"); put("updated_at", i + 1)
            })
        }
        repo.savePdfMark(PdfMark("mark", notebook, page, PdfMarkKind.HIGHLIGHT, 0xff000000.toInt(),
            emptyList(), null, null, "sharedterm PDF", null, 1, 1))
        val result = repo.searchResults("sharedterm")
        assertEquals(121, result.totalMatches)
        assertEquals(100, result.hits.size)
        assertTrue(result.truncated)
        assertEquals(120, result.countFor(SearchFilter.Typed))
        assertEquals(100, result.hitsFor(SearchFilter.Typed).size)
        assertEquals(1, result.countFor(SearchFilter.Pdf))
        assertEquals("pdf_mark", result.hitsFor(SearchFilter.Pdf).single().source)
        assertEquals(0, result.countFor(SearchFilter.Handwriting))
        assertTrue(result.filteredHits.values.all { it.size <= SearchResults.MAX_DISPLAY_RESULTS })
    }

    @Test fun lightweightCoverPreservesMixedNotebookAppearanceAndSkipsDeletedPages() = withRepo { repo ->
        val notebook = repo.createNotebook("Cover fixture", null)
        val initialPages = repo.pages(notebook).first()
        val first = initialPages.firstOrNull()?.id ?: repo.addPage(notebook, PageKind.LINED)
        val pdf = repo.addPage(notebook, PageKind.PDF)
        val cover = repo.notebookCover(notebook).first()
        assertEquals(first, cover.page?.id)
        assertTrue("PDF badge must remain even when the cover is not a PDF", cover.hasPdf)
        repo.helper.writableDatabase.update("pages", ContentValues().apply { put("deleted_at", 1) }, "id = ?", arrayOf(first))
        assertEquals(pdf, repo.notebookCover(notebook).first().page?.id)
        repo.helper.writableDatabase.update("pages", ContentValues().apply { put("deleted_at", 1) }, "id = ?", arrayOf(pdf))
        assertEquals(NotebookCover(null, false), repo.notebookCover(notebook).first())
    }
}
