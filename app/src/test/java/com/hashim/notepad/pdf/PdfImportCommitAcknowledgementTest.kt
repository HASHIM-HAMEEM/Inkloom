package com.hashim.notepad.pdf

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.NotePadRepository
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PdfImportCommitAcknowledgementTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private val uri = Uri.parse("content://qa.commit/new.pdf")

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        reset()
        context.deleteDatabase("notepad.db")
        File(context.filesDir, "assets").deleteRecursively()
        repo = NotePadRepository.get(context)
    }

    @After fun cleanup() { reset(); File(context.filesDir, "assets").deleteRecursively() }

    private fun reset() {
        NotePadRepository::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            (get(null) as? NotePadRepository)?.helper?.close()
            set(null, null)
        }
    }

    private fun importer(reader: suspend (File, String?) -> List<Pair<Float, Float>> = { _, _ -> listOf(400f to 600f) }) =
        PdfImporter(context, repo, inputFactory = { ByteArrayInputStream("%PDF-1.7\nSynthetic QA fixture content\n%%EOF\n".toByteArray()) },
            pageSizeReader = reader, queueAutomaticOcr = {})

    private fun count(table: String) = repo.helper.readableDatabase.rawQuery("select count(*) from $table", null).use { it.moveToFirst(); it.getLong(0) }

    @Test fun acknowledgementSeesDurableRowsAndFollowupFailureStillReturnsSavedNotebook() = runBlocking {
        var acknowledged: String? = null
        val id = importer().importAsNotebook(uri, onCommitted = { savedId ->
            acknowledged = savedId
            assertEquals(1L, count("notebooks"))
            assertEquals(1L, count("pages"))
            assertEquals(1L, count("assets"))
            assertTrue(repo.helper.readableDatabase.rawQuery("pragma foreign_key_check", null).use { !it.moveToFirst() })
            throw IOException("Synthetic optional follow-up failure")
        })
        assertEquals(acknowledged, id)
        assertEquals(1L, count("notebooks"))
        assertTrue(File(context.filesDir, "assets").listFiles().orEmpty().any { it.extension == "pdf" })
    }

    @Test fun cancellationAfterCommitKeepsOneAcknowledgedNotebookAndItsFile() = runBlocking {
        val committed = CompletableDeferred<String>()
        val release = CompletableDeferred<Unit>()
        val acknowledgements = AtomicInteger()
        val job = async(Dispatchers.Default) {
            importer().importAsNotebook(uri, onCommitted = { id ->
                acknowledgements.incrementAndGet()
                committed.complete(id)
                release.await()
            })
        }
        withTimeout(10_000) { committed.await() }
        job.cancel()
        release.complete(Unit)
        job.join()
        assertEquals(1, acknowledgements.get())
        assertEquals(1L, count("notebooks"))
        assertEquals(1L, count("pages"))
        assertEquals(1L, count("assets"))
        assertTrue(File(context.filesDir, "assets").listFiles().orEmpty().any { it.extension == "pdf" })
    }

    @Test fun failedValidationDoesNotAcknowledgeOrCreateAnyRows() = runBlocking {
        val acknowledgements = AtomicInteger()
        val failure = runCatching {
            importer { _, _ -> throw InvalidPdfException("Synthetic invalid PDF") }.importAsNotebook(uri,
                onCommitted = { acknowledgements.incrementAndGet() })
        }.exceptionOrNull()
        assertTrue(failure is InvalidPdfException)
        assertEquals(0, acknowledgements.get())
        assertEquals(0L, count("notebooks"))
        assertEquals(0L, count("assets"))
    }
}
