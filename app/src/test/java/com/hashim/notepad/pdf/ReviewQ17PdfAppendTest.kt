package com.hashim.notepad.pdf

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import io.legere.pdfiumandroid.api.PdfPasswordException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Real staged-import/repository regressions for the PagesScreen append seam. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ17PdfAppendTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetRepositorySingleton()
        context.deleteDatabase("notepad.db")
        File(context.filesDir, "assets").deleteRecursively()
        repo = NotePadRepository.get(context)
    }

    @After
    fun tearDown() {
        File(context.filesDir, "assets").deleteRecursively()
        resetRepositorySingleton()
    }

    @Test
    fun blockingProviderCopyRunsOffCallerAndCommitsPdfPagesAtomically() = runBlocking {
        val notebookId = repo.createNotebook("Existing", null)
        val existingPageId = repo.addPage(notebookId, PageKind.BLANK)
        val outboxBefore = count("outbox")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val copyThread = AtomicReference<Thread>()
        val queueInvocations = AtomicInteger()
        val importer = importerWith(
            source = BlockingInputStream(pdfBytes(), started, release, copyThread),
            pageSizes = listOf(595f to 842f, 595f to 842f),
            queueInvocations = queueInvocations,
        )

        val job = async(Dispatchers.Default) {
            importer.appendToNotebook(notebookId, android.net.Uri.parse("content://q17/slow.pdf"), onProgress = queueProgress())
        }
        assertTrue("append never opened the provider stream", started.await(5, TimeUnit.SECONDS))
        assertNotNull(copyThread.get())
        assertFalse("provider copy ran on the main thread", copyThread.get()!!.name.contains("main", ignoreCase = true))
        assertEquals("pages committed before provider copy completed", 1, repo.pages(notebookId).first().size)
        assertEquals("asset committed before provider copy completed", 0L, count("assets"))
        assertEquals("outbox changed before provider copy completed", outboxBefore, count("outbox"))
        assertEquals("OCR queue invoked before provider copy completed", 0, queueInvocations.get())
        release.countDown()
        val result = job.await()

        assertTrue(result.committed)
        assertTrue(result.ocrQueued)
        assertEquals(1, queueInvocations.get())
        val pages = repo.pages(notebookId).first()
        assertEquals(3, pages.size)
        assertTrue(pages.any { it.id == existingPageId && it.kind == PageKind.BLANK })
        assertEquals(2, pages.count { it.kind == PageKind.PDF })
        assertTrue("existing outbox rows were lost", count("outbox") >= outboxBefore)
        val pdfAsset = repo.asset(pages.last { it.kind == PageKind.PDF }.assetId!!)
        assertNotNull(pdfAsset)
        assertTrue(File(pdfAsset!!.localPath).isFile)
        assertEquals(pdfBytes().size.toLong(), pdfAsset.byteSize)
    }

    @Test
    fun cancellationDuringProviderCopyLeavesNoStagedBytesLeaseOrPages() = runBlocking {
        val notebookId = repo.createNotebook("Existing", null)
        repo.addPage(notebookId, PageKind.BLANK)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val importer = importerWith(
            source = BlockingInputStream(ByteArray(128 * 1024) { 7 }, started, release, AtomicReference()),
            pageSizes = listOf(595f to 842f),
        )
        val job = async(Dispatchers.Default) {
            importer.appendToNotebook(notebookId, android.net.Uri.parse("content://q17/cancel.pdf"), onProgress = queueProgress())
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        job.cancel()
        release.countDown()
        val cancellation = runCatching { job.await() }.exceptionOrNull()

        assertTrue("append cancellation was not observed", cancellation is CancellationException)
        assertEquals(1, repo.pages(notebookId).first().size)
        assertTrue(assetChildren().none { it.name != ".ownership" })
        assertTrue(leaseMarkers().isEmpty())
    }

    @Test
    fun validationOrRepositoryFailureDeletesStagedFileAndRollsBackAssetRows() = runBlocking {
        val source = pdfBytes().also { require(it.size > 16) }
        val importer = importerWith(
            source = ByteArrayInputStream(source),
            pageSizes = listOf(595f to 842f),
        )
        val error = runCatching {
            importer.appendToNotebook("missing-notebook", android.net.Uri.parse("content://q17/missing.pdf"), onProgress = queueProgress())
        }.exceptionOrNull()

        assertNotNull("append unexpectedly committed against a missing notebook", error)
        assertEquals(0L, count("assets"))
        assertTrue(assetChildren().none { it.name != ".ownership" })
        assertTrue(leaseMarkers().isEmpty())
    }

    @Test
    fun ocrQueueFailureDoesNotTurnCommittedAppendIntoImportFailure() = runBlocking {
        val notebookId = repo.createNotebook("Existing", null)
        repo.addPage(notebookId, PageKind.BLANK)
        val importer = PdfImporter(
            context = context,
            repo = repo,
            inputFactory = { ByteArrayInputStream(pdfBytes()) },
            pageSizeReader = { _, _ -> listOf(595f to 842f) },
            queueAutomaticOcr = { error("simulated later OCR queue failure") },
        )

        val result = importer.appendToNotebook(notebookId, android.net.Uri.parse("content://q17/ocr.pdf"), onProgress = queueProgress())

        assertTrue(result.committed)
        assertFalse(result.ocrQueued)
        assertEquals(2, repo.pages(notebookId).first().size)
        assertEquals(1L, count("assets"))
    }

    @Test
    fun nativePasswordFailuresRetryWithExactPasswordAndCommitOnlySuccess() = runBlocking {
        val notebookId = repo.createNotebook("Existing", null)
        val existingPageId = repo.addPage(notebookId, PageKind.BLANK)
        val beforeOutbox = count("outbox")
        val suppliedPasswords = mutableListOf<String?>()
        val exactPassword = " p@ss / exact "
        val importer = PdfImporter(
            context = context,
            repo = repo,
            inputFactory = { ByteArrayInputStream(pdfBytes()) },
            pageSizeReader = { _, password ->
                suppliedPasswords += password
                if (password != exactPassword) throw PdfPasswordException()
                listOf(595f to 842f)
            },
            queueAutomaticOcr = {},
        )

        val required = runCatching {
            importer.appendToNotebook(notebookId, android.net.Uri.parse("content://q17/protected.pdf"))
        }.exceptionOrNull()
        assertTrue("native password failure was not classified as required", required is PdfPasswordRequiredException)
        assertFailedAppendLeavesExistingPage(notebookId, existingPageId, beforeOutbox)

        val incorrect = runCatching {
            importer.appendToNotebook(
                notebookId,
                android.net.Uri.parse("content://q17/protected.pdf"),
                password = "wrong",
            )
        }.exceptionOrNull()
        assertTrue("native password failure was not classified as incorrect", incorrect is PdfPasswordIncorrectException)
        assertFailedAppendLeavesExistingPage(notebookId, existingPageId, beforeOutbox)

        val success = importer.appendToNotebook(
            notebookId,
            android.net.Uri.parse("content://q17/protected.pdf"),
            password = exactPassword,
        )
        assertTrue(success.committed)
        assertTrue(success.ocrQueued)
        assertEquals(listOf(null, "wrong", exactPassword), suppliedPasswords)
        val pages = repo.pages(notebookId).first()
        assertEquals(2, pages.size)
        assertTrue(pages.any { it.id == existingPageId && it.kind == PageKind.BLANK })
        assertEquals(1, pages.count { it.kind == PageKind.PDF })
        assertEquals(1L, count("assets"))
        assertEquals(beforeOutbox + 2L, count("outbox"))
        assertTrue(assetChildren().any { it.extension == "pdf" && it.isFile })
    }

    @Test
    fun nativePasswordCancellationAfterCopyDiscardsStageAndLeavesNotebookUntouched() = runBlocking {
        val notebookId = repo.createNotebook("Existing", null)
        val existingPageId = repo.addPage(notebookId, PageKind.BLANK)
        val beforeOutbox = count("outbox")
        val importer = PdfImporter(
            context = context,
            repo = repo,
            inputFactory = { ByteArrayInputStream(pdfBytes()) },
            pageSizeReader = { _, _ -> throw CancellationException("cancelled while opening native PDF") },
            queueAutomaticOcr = {},
        )

        val cancellation = runCatching {
            importer.appendToNotebook(
                notebookId,
                android.net.Uri.parse("content://q17/cancel-native.pdf"),
                password = "should-not-be-persisted",
            )
        }.exceptionOrNull()

        assertTrue("native cancellation was swallowed", cancellation is CancellationException)
        assertFailedAppendLeavesExistingPage(notebookId, existingPageId, beforeOutbox)
    }

    private fun importerWith(
        source: InputStream,
        pageSizes: List<Pair<Float, Float>>,
        queueInvocations: AtomicInteger? = null,
    ): PdfImporter =
        PdfImporter(
            context = context,
            repo = repo,
            inputFactory = { source },
            pageSizeReader = { _, _ -> pageSizes },
            queueAutomaticOcr = { queueInvocations?.incrementAndGet() },
        )

    private fun assertFailedAppendLeavesExistingPage(notebookId: String, existingPageId: String, outboxBefore: Long) {
        val pages = runBlocking { repo.pages(notebookId).first() }
        assertEquals(1, pages.size)
        assertTrue(pages.single().id == existingPageId && pages.single().kind == PageKind.BLANK)
        assertEquals(0L, count("assets"))
        assertEquals(outboxBefore, count("outbox"))
        assertTrue(assetChildren().none { it.name != ".ownership" })
        assertTrue(leaseMarkers().isEmpty())
    }

    private fun resetRepositorySingleton() {
        NotePadRepository::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            (get(null) as? NotePadRepository)?.helper?.close()
            set(null, null)
        }
    }

    private fun queueProgress(): (ImportProgress) -> Unit = {}

    private fun pdfBytes(): ByteArray =
        ("%PDF-1.7\n" + "q17 fixture content\n" + "%%EOF\n").toByteArray()

    private fun count(table: String): Long = repo.helper.readableDatabase.rawQuery("select count(*) from $table", null).use {
        it.moveToFirst()
        it.getLong(0)
    }

    private fun assetChildren(): List<File> = File(context.filesDir, "assets").listFiles().orEmpty().toList()

    private fun leaseMarkers(): List<File> =
        File(context.filesDir, "assets/.ownership").listFiles { file -> file.name.endsWith(".lease") }.orEmpty().toList()

    private class BlockingInputStream(
        bytes: ByteArray,
        private val started: CountDownLatch,
        private val release: CountDownLatch,
        private val thread: AtomicReference<Thread>,
    ) : ByteArrayInputStream(bytes) {
        private var firstRead = true

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (firstRead) {
                firstRead = false
                thread.set(Thread.currentThread())
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "test did not release provider" }
            }
            return super.read(buffer, offset, length)
        }
    }
}
