package com.hashim.notepad.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.ui.shots.RealAppSeed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SubjectDeletionPersistenceTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        repo = RealAppSeed.seed(context)
    }

    @Test
    fun emptyCreatedSubjectIsTombstonedAndStaysDeletedAfterReopening() = runBlocking<Unit> {
        val subjectId = repo.createFolder("Created but empty")
        assertNotNull(repo.folders().first().firstOrNull { it.id == subjectId })

        repo.deleteFolder(subjectId)
        assertTrue(repo.folders().first().none { it.id == subjectId })

        // Repeated deletion is a no-op, not a second timestamp/outbox mutation.
        val tombstoneAfterFirstDelete = folderTimestamps(repo, subjectId)
        repo.deleteFolder(subjectId)
        assertEquals(tombstoneAfterFirstDelete, folderTimestamps(repo, subjectId))

        RealAppSeed.resetRepository()
        val reopened = NotePadRepository.get(context)
        assertTrue(reopened.folders().first().none { it.id == subjectId })
    }

    @Test
    fun nonemptySubjectUnassignsOnlyBooksAndPreservesPagesAssetAndAudioAfterReopening() = runBlocking<Unit> {
        val subjectId = repo.folders().first().first { it.name == "Science" }.id
        val existingBook = repo.notebooks().first().first { it.title == "Cell Biology" }
        val existingPages = repo.pages(existingBook.id).first()
        val asset = Asset(
            id = UUID.randomUUID().toString(),
            kind = "pdf",
            localPath = "/tmp/inkloom-v43-preserved.pdf",
            byteSize = 21,
            sha256 = "a".repeat(64),
            pageCount = 2,
            name = "preserved.pdf",
        )
        val pdfBookId = repo.createPdfNotebook("Subject PDF", asset, listOf(600f to 800f, 600f to 800f), subjectId)
        val pdfPages = repo.pages(pdfBookId).first()
        val recordingId = UUID.randomUUID().toString()
        repo.createAudioRecording(recordingId, pdfBookId, "Lecture recording", startedAt = 1_700_000_000_000L)
        val audioBefore = repo.audioRecordings(pdfBookId).first()
        val folderBeforeDelete = folderTimestamps(repo, subjectId)

        repo.deleteFolder(subjectId)

        val unassigned = repo.notebooks().first().filter { it.id == existingBook.id || it.id == pdfBookId }
        assertEquals(setOf(existingBook.id, pdfBookId), unassigned.map { it.id }.toSet())
        assertTrue(unassigned.all { it.folderId == null })
        assertTrue(repo.folders().first().none { it.id == subjectId })
        assertEquals(existingPages, repo.pages(existingBook.id).first())
        assertEquals(pdfPages, repo.pages(pdfBookId).first())
        assertEquals(asset, repo.asset(asset.id))
        assertEquals(audioBefore, repo.audioRecordings(pdfBookId).first())
        assertTrue(folderTimestamps(repo, subjectId).first >= folderBeforeDelete.first)
        assertNotNull(folderTimestamps(repo, subjectId).second)

        RealAppSeed.resetRepository()
        val reopened = NotePadRepository.get(context)
        assertTrue(reopened.notebooks().first().filter { it.id == existingBook.id || it.id == pdfBookId }.all { it.folderId == null })
        assertEquals(existingPages, reopened.pages(existingBook.id).first())
        assertEquals(pdfPages, reopened.pages(pdfBookId).first())
        assertEquals(asset, reopened.asset(asset.id))
        assertEquals(audioBefore, reopened.audioRecordings(pdfBookId).first())
        assertNull(reopened.folders().first().firstOrNull { it.id == subjectId })
    }

    private fun folderTimestamps(repository: NotePadRepository, id: String): Pair<Long, Long?> =
        repository.helper.readableDatabase.rawQuery(
            "select updated_at, deleted_at from folders where id = ? limit 1",
            arrayOf(id),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            cursor.getLong(0) to if (cursor.isNull(1)) null else cursor.getLong(1)
        } ?: error("Missing folder row $id")
}
