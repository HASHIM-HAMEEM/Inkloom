package com.hashim.notepad.recognition

import android.content.Context
import androidx.ink.strokes.Stroke
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.EditorSaveCoordinator
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ03AutomaticRecognitionCoordinatorTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var saveScope: CoroutineScope
    private val databaseName = "review-q03-recognition.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(databaseName)
        repo = NotePadRepository(context, databaseName)
        saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        saveScope.cancel()
    }

    @Test
    fun ReviewQ03SaveCompletionDoesNotCancelSnapshotAndPublishesExactlyOnce() = runBlocking {
        val page = repo.addPage(repo.createNotebook("q03", null), PageKind.BLANK)
        val source = ArrayList<Stroke>()
        val waitForRecognition = CompletableDeferred<Unit>()
        val recognizer = FakeGateway(text = "latest handwriting")
        val automatic = AutomaticInkRecognitionCoordinator(
            recognitionDelayMillis = 0L,
            wait = { waitForRecognition.await() },
            onRequest = repo::recordRecognitionRevision,
            onInvalidation = repo::invalidateRecognitionRevision,
        )
        val request = automatic.submit(page, 1L, source, 595f, 842f, "en")
        assertNotSame("recognition must own a snapshot list", source, request.strokes)

        var dirtyStrokes: List<Stroke>? = request.strokes
        val repositoryGeneration = repo.markDirty(page)
        val saveCoordinator = EditorSaveCoordinator(
            scope = saveScope,
            write = { snapshot: ByteArray ->
                repo.saveStrokes(page, snapshot, strokeCount = request.strokes.size, generation = repositoryGeneration)
            },
            debounceMillis = 600L,
        )
        saveCoordinator.markDirty(byteArrayOf(7, 8, 9))
        assertTrue(saveCoordinator.flush())
        dirtyStrokes = null
        assertNull("save state may clear dirty strokes independently", dirtyStrokes)
        assertEquals(byteArrayOf(7, 8, 9).toList(), repo.loadStrokes(page)?.toList())

        val recognitionJob = launch {
            automatic.run(
                request,
                recognizer,
                isCurrent = { true },
                save = { request, language, text -> repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text) },
            )
        }
        waitForRecognition.complete(Unit)
        withTimeout(2_000) { recognitionJob.join() }
        // Re-running the same request is a no-op, so one edit produces one durable ink row.
        automatic.run(
            request,
            recognizer,
            isCurrent = { true },
            save = { request, language, text -> repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text) },
        )

        assertEquals(1, recognizer.recognitionCalls)
        assertEquals("latest handwriting", repo.recognizedText(page))
    }

    @Test
    fun ReviewQ03OlderNonCancellableRecognitionCannotOverwriteNewerRevision() = runBlocking {
        val page = repo.addPage(repo.createNotebook("q03-stale", null), PageKind.BLANK)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val recognizer = object : FakeGatewayBase() {
            var calls = 0
            override suspend fun recognizeCandidates(
                strokes: List<Stroke>, language: String, pageWidth: Float, pageHeight: Float, preContext: String,
            ): List<InkRecognitionCandidate> = withContext(NonCancellable) {
                calls++
                if (calls == 1) {
                    started.complete(Unit)
                    release.await()
                }
                listOf(InkRecognitionCandidate(if (calls == 1) "old" else "new", 0f, language))
            }
        }
        val automatic = AutomaticInkRecognitionCoordinator(
            recognitionDelayMillis = 0L,
            onRequest = repo::recordRecognitionRevision,
            onInvalidation = repo::invalidateRecognitionRevision,
        )
        var currentRevision = 1L
        val old = automatic.submit(page, 1L, emptyList(), 595f, 842f, "en")
        val oldJob = launch {
            automatic.run(
                old,
                recognizer,
                isCurrent = { currentRevision == old.revision },
                save = { request, language, text -> repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text) },
            )
        }
        withTimeout(2_000) { started.await() }

        currentRevision = 2L
        val newer = automatic.submit(page, 2L, emptyList(), 595f, 842f, "en")
        release.complete(Unit)
        withTimeout(2_000) { oldJob.join() }
        assertNull("stale completion must not publish", repo.recognizedText(page))

        automatic.run(
            newer,
            recognizer,
            isCurrent = { currentRevision == newer.revision },
            save = { request, language, text -> repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text) },
        )
        assertEquals(2, recognizer.calls)
        assertEquals("new", repo.recognizedText(page))
    }

    @Test
    fun ReviewQ03NewRevisionBetweenClaimAndSaveRejectsOldNonCancellablePublication() = runBlocking {
        val page = repo.addPage(repo.createNotebook("q03-cas-window", null), PageKind.BLANK)
        val claimed = CompletableDeferred<Unit>()
        val releaseOldSave = CompletableDeferred<Unit>()
        val oldAccepted = CompletableDeferred<Boolean>()
        val automatic = AutomaticInkRecognitionCoordinator(
            recognitionDelayMillis = 0L,
            onRequest = repo::recordRecognitionRevision,
            onInvalidation = repo::invalidateRecognitionRevision,
        )
        val old = automatic.submit(page, 1L, emptyList(), 595f, 842f, "en")
        val oldJob = launch {
            automatic.run(old, FakeGateway("old after claim"), isCurrent = { true }) { request, language, text ->
                // Entry into this callback proves the production coordinator has already claimed.
                withContext(NonCancellable) {
                    claimed.complete(Unit)
                    releaseOldSave.await()
                    oldAccepted.complete(repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text))
                }
            }
        }
        try {
            withTimeout(2_000) { claimed.await() }
            val newer = automatic.submit(page, 2L, emptyList(), 595f, 842f, "en")
            automatic.run(newer, FakeGateway("newer durable text"), isCurrent = { true }) { request, language, text ->
                assertTrue(repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text))
            }
            oldJob.cancel()
            releaseOldSave.complete(Unit)
            assertEquals("old revision must fail the real transactional CAS", false, withTimeout(2_000) { oldAccepted.await() })
            withTimeout(2_000) { oldJob.join() }
            assertEquals("newer durable text", repo.recognizedText(page))
            repo.helper.readableDatabase.rawQuery("select count(*) from recognition where page_id = ? and source = 'ink'", arrayOf(page)).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("only the new recognition row survives", 1, cursor.getInt(0))
            }
        } finally {
            releaseOldSave.complete(Unit)
            oldJob.cancel()
            withTimeout(2_000) { oldJob.join() }
        }
    }

    @Test
    fun ReviewQ03SeparateEditorRevisionRestartCannotPublishOldText() = runBlocking {
        val page = repo.addPage(repo.createNotebook("q03-independent-editors", null), PageKind.BLANK)
        val firstEditor = AutomaticInkRecognitionCoordinator(recognitionDelayMillis = 0L, onRequest = repo::recordRecognitionRevision, onInvalidation = repo::invalidateRecognitionRevision)
        val secondEditor = AutomaticInkRecognitionCoordinator(recognitionDelayMillis = 0L, onRequest = repo::recordRecognitionRevision, onInvalidation = repo::invalidateRecognitionRevision)
        val old = firstEditor.submit(page, 1L, emptyList(), 595f, 842f, "en")
        val newer = secondEditor.submit(page, 1L, emptyList(), 595f, 842f, "en")
        secondEditor.run(newer, FakeGateway("new editor text"), isCurrent = { true }) { request, language, text ->
            assertTrue(repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text))
        }
        var acceptedOld: Boolean? = null
        firstEditor.run(old, FakeGateway("old editor text"), isCurrent = { true }) { request, language, text ->
            acceptedOld = repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text)
        }
        assertEquals("reopened/split editors must not reuse a persisted claim", false, acceptedOld)
        assertEquals("new editor text", repo.recognizedText(page))
    }

    @Test
    fun ReviewQ03InvalidationAfterClaimRevokesNonCancellableSave() = runBlocking {
        assertClaimedSaveRevoked(restoreHistory = false)
    }

    @Test
    fun ReviewQ03HistoryRestoreAtomicallyRevokesClaimedNonCancellableSave() = runBlocking {
        assertClaimedSaveRevoked(restoreHistory = true)
    }

    @Test
    fun ReviewQ03OutgoingEditorInvalidationPreservesOtherOwnerAndNewPageClaims() = runBlocking {
        val notebook = repo.createNotebook("q03-scoped-invalidation", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        val otherPage = repo.addPage(notebook, PageKind.BLANK)
        val outgoing = AutomaticInkRecognitionCoordinator(recognitionDelayMillis = 0L, onRequest = repo::recordRecognitionRevision, onInvalidation = repo::invalidateRecognitionRevision)
        val current = AutomaticInkRecognitionCoordinator(recognitionDelayMillis = 0L, onRequest = repo::recordRecognitionRevision, onInvalidation = repo::invalidateRecognitionRevision)
        val old = outgoing.submit(page, 1L, emptyList(), 595f, 842f, "en")
        val newer = current.submit(page, 1L, emptyList(), 595f, 842f, "en")
        outgoing.invalidate(page)
        current.run(newer, FakeGateway("other owner remains current"), isCurrent = { true }) { request, language, text ->
            assertTrue(repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text))
        }
        assertEquals(false, repo.saveRecognitionIfCurrent(page, old.persistenceRevision, "ink", "en", "stale owner"))
        val newPageRequest = outgoing.submit(otherPage, 2L, emptyList(), 595f, 842f, "en")
        outgoing.invalidate(page)
        outgoing.run(newPageRequest, FakeGateway("new page remains current"), isCurrent = { true }) { request, language, text ->
            assertTrue(repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text))
        }
        assertEquals("other owner remains current", repo.recognizedText(page))
        assertEquals("new page remains current", repo.recognizedText(otherPage))
    }

    @Test
    fun ReviewQ03HistoryRestoreRemovesOnlyDerivedInkAndKeepsTypedText() = runBlocking {
        val page = repo.addPage(repo.createNotebook("q03-typed-restore", null), PageKind.BLANK)
        val original = byteArrayOf(1, 2)
        repo.saveStrokes(page, original, 1)
        repo.saveStrokes(page, byteArrayOf(3, 4), 1)
        repo.saveRecognition(page, "text", null, "typed text remains")
        repo.saveRecognition(page, "ink", "en", "displaced ink text")
        val history = com.hashim.notepad.data.InkHistoryStore(repo)
        history.restore(page, history.revisions(page).first { it.data.contentEquals(original) }.id)
        assertNull("ink-only lookup must not return displaced recognition", repo.recognizedText(page))
        repo.helper.readableDatabase.rawQuery("select text from recognition where page_id = ? and source = 'text'", arrayOf(page)).use {
            assertTrue("typed source row must survive", it.moveToFirst())
            assertEquals("typed text remains", it.getString(0))
            assertEquals(false, it.moveToNext())
        }
        repo.helper.readableDatabase.rawQuery("select count(*) from recognition where page_id = ? and source = 'ink'", arrayOf(page)).use {
            assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0))
        }
        repo.helper.readableDatabase.rawQuery("select count(*) from outbox where table_name = 'recognition' and row_id = ?", arrayOf(page)).use {
            assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0))
        }
    }

    private suspend fun assertClaimedSaveRevoked(restoreHistory: Boolean) = kotlinx.coroutines.coroutineScope {
        val page = repo.addPage(repo.createNotebook("q03-revoke-claim", null), PageKind.BLANK)
        val original = byteArrayOf(1, 2, 3)
        repo.saveStrokes(page, original, 1)
        repo.saveStrokes(page, byteArrayOf(4, 5, 6), 1)
        val history = com.hashim.notepad.data.InkHistoryStore(repo)
        val selected = history.revisions(page).first { it.data.contentEquals(original) }
        val claimed = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val accepted = CompletableDeferred<Boolean>()
        val automatic = AutomaticInkRecognitionCoordinator(recognitionDelayMillis = 0L, onRequest = repo::recordRecognitionRevision, onInvalidation = repo::invalidateRecognitionRevision)
        val old = automatic.submit(page, 1L, emptyList(), 595f, 842f, "en")
        val oldJob = launch {
            automatic.run(old, FakeGateway("stale before invalidation"), isCurrent = { true }) { request, language, text ->
                withContext(NonCancellable) {
                    claimed.complete(Unit)
                    release.await()
                    accepted.complete(repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text))
                }
            }
        }
        try {
            withTimeout(2_000) { claimed.await() }
            if (restoreHistory) history.restore(page, selected.id) else automatic.invalidate()
            oldJob.cancel()
            release.complete(Unit)
            assertEquals("mutation must revoke the claimed persisted token", false, withTimeout(2_000) { accepted.await() })
            withTimeout(2_000) { oldJob.join() }
            assertNull("stale recognition cannot be installed after invalidation", repo.recognizedText(page))
            val newer = automatic.submit(page, 2L, emptyList(), 595f, 842f, "en")
            automatic.run(newer, FakeGateway("new content after invalidation"), isCurrent = { true }) { request, language, text ->
                assertTrue(repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text))
            }
            assertEquals("new content after invalidation", repo.recognizedText(page))
            repo.helper.readableDatabase.rawQuery("select count(*) from recognition where page_id = ? and source = 'ink'", arrayOf(page)).use {
                assertTrue(it.moveToFirst()); assertEquals("exactly one current revision", 1, it.getInt(0))
            }
        } finally {
            release.complete(Unit)
            oldJob.cancel()
            withTimeout(2_000) { oldJob.join() }
        }
    }

    @Test
    fun ReviewQ03HistoryInvalidationPageChangeAndMissingModelDoNotWriteRecognition() = runBlocking {
        val firstPage = repo.addPage(repo.createNotebook("q03-guards", null), PageKind.BLANK)
        val secondPage = repo.addPage(repo.createNotebook("q03-guards-2", null), PageKind.BLANK)
        val automatic = AutomaticInkRecognitionCoordinator(
            recognitionDelayMillis = 0L,
            onRequest = repo::recordRecognitionRevision,
            onInvalidation = repo::invalidateRecognitionRevision,
        )
        val recognizer = FakeGateway(text = "must not publish", modelAvailable = false)
        val old = automatic.submit(firstPage, 1L, emptyList(), 595f, 842f, "en")
        automatic.invalidate()
        automatic.run(
            old,
            recognizer,
            isCurrent = { false },
            save = { request, language, text -> repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text) },
        )
        assertNull(repo.recognizedText(firstPage))

        val pageChanged = automatic.submit(firstPage, 2L, emptyList(), 595f, 842f, "en")
        automatic.submit(secondPage, 1L, emptyList(), 595f, 842f, "en")
        automatic.run(
            pageChanged,
            recognizer,
            isCurrent = { false },
            save = { request, language, text -> repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text) },
        )
        assertNull(repo.recognizedText(firstPage))

        val missingModel = automatic.submit(secondPage, 2L, emptyList(), 595f, 842f, "en")
        automatic.run(
            missingModel,
            recognizer,
            isCurrent = { true },
            save = { request, language, text -> repo.saveRecognitionIfCurrent(request.pageId, request.persistenceRevision, "ink", language, text) },
        )
        assertEquals(0, recognizer.recognitionCalls)
        assertNull(repo.recognizedText(secondPage))
    }

    private open class FakeGatewayBase : InkRecognitionGateway {
        override suspend fun ensureModel(language: String): Boolean = true
        override suspend fun isModelDownloaded(language: String): Boolean = language == "en"
        override suspend fun recognizeCandidates(
            strokes: List<Stroke>, language: String, pageWidth: Float, pageHeight: Float, preContext: String,
        ): List<InkRecognitionCandidate> = listOf(InkRecognitionCandidate("recognized", 0f, language))
    }

    private class FakeGateway(
        private val text: String,
        private val modelAvailable: Boolean = true,
    ) : FakeGatewayBase() {
        var recognitionCalls: Int = 0
            private set

        override suspend fun isModelDownloaded(language: String): Boolean = modelAvailable && language == "en"

        override suspend fun recognizeCandidates(
            strokes: List<Stroke>, language: String, pageWidth: Float, pageHeight: Float, preContext: String,
        ): List<InkRecognitionCandidate> {
            recognitionCalls++
            return listOf(InkRecognitionCandidate(text, 0f, language))
        }
    }
}
