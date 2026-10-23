package com.hashim.notepad.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.ui.shots.RealAppSeed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LibraryMovePersistenceTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        repo = RealAppSeed.seed(context)
    }
    @Test fun pdfMoveAndUndoPreservePagesAssetBytesAndStoredPaper() = runBlocking<Unit> {
        val folders = repo.folders().first()
        val science = folders.first { it.name == "Science" }.id
        val studio = folders.first { it.name == "Studio" }.id
        val file = File(context.filesDir, "move-test.pdf").apply { writeText("PDF metadata fixture; never uploaded") }
        val bytes = file.readBytes()
        val asset = Asset(UUID.randomUUID().toString(), "pdf", file.absolutePath, file.length(), "0".repeat(64), 2, file.name)
        val id = repo.createPdfNotebook("Lecture PDF", asset, listOf(600f to 800f, 600f to 800f), science)
        val before = repo.notebooks().first().first { it.id == id }
        val pages = repo.pages(id).first()
        repo.moveNotebookToFolder(id, studio)
        RealAppSeed.resetRepository()
        val reopened = NotePadRepository.get(context)
        val moved = reopened.notebooks().first().first { it.id == id }
        assertEquals(studio, moved.folderId)
        assertEquals(before.coverColor, moved.coverColor)
        assertEquals(pages.map { it.id }, reopened.pages(id).first().map { it.id })
        assertEquals(pages.map { it.assetId }, reopened.pages(id).first().map { it.assetId })
        assertArrayEquals(bytes, file.readBytes())
        reopened.moveNotebookToFolder(id, science)
        assertEquals(science, reopened.notebooks().first().first { it.id == id }.folderId)
    }
    @Test fun deletedSubjectCannotPartiallyMoveANotebook() = runBlocking<Unit> {
        val source = repo.notebooks().first().first { it.title == "Cell Biology" }
        val studio = repo.folders().first().first { it.name == "Studio" }
        repo.deleteFolder(studio.id)
        try {
            repo.moveNotebookToFolder(source.id, studio.id)
            fail("Deleted subject accepted a move")
        } catch (_: IllegalArgumentException) { }
        val after = repo.notebooks().first().first { it.id == source.id }
        assertEquals(source.folderId, after.folderId)
        assertEquals(source.updatedAt, after.updatedAt)
    }
    @Test fun movingDeletedNotebookDoesNotResurrectIt() = runBlocking<Unit> {
        val source = repo.notebooks().first().first { it.title == "Cell Biology" }
        val studio = repo.folders().first().first { it.name == "Studio" }
        repo.deleteNotebook(source.id)
        try {
            repo.moveNotebookToFolder(source.id, studio.id)
            fail("Deleted notebook accepted a move")
        } catch (_: IllegalArgumentException) { }
        assertTrue(repo.notebooks().first().none { it.id == source.id })
    }
    @Test fun noSubjectMoveIsPersisted() = runBlocking<Unit> {
        val source = repo.notebooks().first().first { it.title == "Cell Biology" }
        repo.moveNotebookToFolder(source.id, null)
        RealAppSeed.resetRepository()
        assertNull(NotePadRepository.get(context).notebooks().first().first { it.id == source.id }.folderId)
    }
}
