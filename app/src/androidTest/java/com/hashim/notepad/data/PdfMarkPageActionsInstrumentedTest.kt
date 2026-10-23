package com.hashim.notepad.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfMarkPageActionsInstrumentedTest {
    @Test
    fun deletingMarkedPageTombstonesOnlyItsMarks() = runBlocking {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "pdf-mark-page-delete-test.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Marked pages", null)
            val deletedPageId = repo.addPage(notebookId, PageKind.PDF, widthPt = 612f, heightPt = 792f)
            val retainedPageId = repo.addPage(notebookId, PageKind.PDF, widthPt = 612f, heightPt = 792f)
            val deletedMark = mark("deleted-mark", notebookId, deletedPageId, "delete me")
            val retainedMark = mark("retained-mark", notebookId, retainedPageId, "keep me")
            repo.savePdfMark(deletedMark)
            repo.savePdfMark(retainedMark)

            repo.deletePage(deletedPageId)

            val activeMarks = repo.pdfMarks(notebookId).first()
            assertEquals(listOf(retainedMark.id), activeMarks.map { it.id })
            assertEquals(1, queryInt(repo, "select deleted from pdf_marks where id = ?", deletedMark.id))
            assertEquals(0, queryInt(repo, "select deleted from pdf_marks where id = ?", retainedMark.id))
            assertEquals(
                1,
                queryInt(
                    repo,
                    "select count(*) from outbox where table_name = 'pdf_marks' and row_id = ?",
                    deletedMark.id,
                ),
            )
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun duplicatingMarkedPageClonesIndependentEquivalentMarks() = runBlocking {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "pdf-mark-page-duplicate-test.db"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Marked pages", null)
            val sourcePageId = repo.addPage(notebookId, PageKind.PDF, widthPt = 612f, heightPt = 792f)
            val sourceMark = mark("source-mark", notebookId, sourcePageId, "duplicate me")
            repo.savePdfMark(sourceMark)

            val duplicatePageId = repo.duplicatePage(sourcePageId)

            val activeMarks = repo.pdfMarks(notebookId).first()
            assertEquals(2, activeMarks.size)
            val duplicateMark = activeMarks.single { it.pageId == duplicatePageId }
            val originalMark = activeMarks.single { it.id == sourceMark.id }
            assertNotEquals(sourceMark.id, duplicateMark.id)
            assertNotEquals(sourceMark.pageId, duplicateMark.pageId)
            assertEquals(sourceMark.notebookId, duplicateMark.notebookId)
            assertEquals(sourceMark.kind, duplicateMark.kind)
            assertEquals(sourceMark.colorArgb, duplicateMark.colorArgb)
            assertEquals(sourceMark.quads, duplicateMark.quads)
            assertEquals(sourceMark.charStart, duplicateMark.charStart)
            assertEquals(sourceMark.charEnd, duplicateMark.charEnd)
            assertEquals(sourceMark.text, duplicateMark.text)
            assertEquals(sourceMark.note, duplicateMark.note)
            assertEquals(sourceMark.createdAt, duplicateMark.createdAt)
            assertEquals(sourceMark.id, originalMark.id)
            assertEquals(sourceMark.pageId, originalMark.pageId)
            assertTrue(
                queryInt(
                    repo,
                    "select count(*) from outbox where table_name = 'pdf_marks' and row_id = ?",
                    duplicateMark.id,
                ) == 1,
            )
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    private fun mark(id: String, notebookId: String, pageId: String, text: String): PdfMark =
        PdfMark(
            id = id,
            notebookId = notebookId,
            pageId = pageId,
            kind = PdfMarkKind.HIGHLIGHT,
            colorArgb = 0x66FF00FF,
            quads = listOf(10f, 20f, 110f, 20f, 10f, 34f, 110f, 34f),
            charStart = 2,
            charEnd = 12,
            text = text,
            note = "keep the geometry",
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_000_000L,
        )

    private fun queryInt(repo: NotePadRepository, sql: String, rowId: String): Int =
        repo.helper.readableDatabase.rawQuery(sql, arrayOf(rowId)).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getInt(0)
        }
}
