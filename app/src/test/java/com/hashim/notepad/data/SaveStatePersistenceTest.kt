package com.hashim.notepad.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SaveStatePersistenceTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private val databaseName = "save-state-test.db"

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(databaseName)
        repo = NotePadRepository(context, databaseName)
    }

    @Test fun savedIsEmittedOnlyAfterCommittedWriteAndSurvivesReopen() = runBlocking {
        val page = repo.addPage(repo.createNotebook("save", null), PageKind.BLANK)
        val generation = repo.markDirty(page)
        assertEquals(SavePhase.DIRTY, repo.saveState(page).value.phase)
        val result = repo.saveStrokes(page, byteArrayOf(1, 2, 3), 3, generation = generation)
        assertEquals(1, result.revision)
        assertEquals(SavePhase.SAVED, repo.saveState(page).value.phase)
        assertEquals(generation, repo.saveState(page).value.lastGoodGeneration)

        val reopened = NotePadRepository(context, databaseName)
        assertArrayEquals(byteArrayOf(1, 2, 3), reopened.loadStrokes(page))
    }

    @Test fun failedPageTouchRollsBackStrokeAndKeepsLastGoodContent() = runBlocking {
        val page = repo.addPage(repo.createNotebook("rollback", null), PageKind.BLANK)
        repo.saveStrokes(page, byteArrayOf(4, 5), 2)
        val lastGood = repo.saveState(page).value.lastGoodGeneration
        val db = repo.helper.writableDatabase
        db.execSQL("create trigger fail_save_page before update on pages when id = '$page' begin select raise(abort, 'test interruption'); end")

        val generation = repo.markDirty(page)
        val failure = runCatching { repo.saveStrokes(page, byteArrayOf(9, 9, 9), 3, generation = generation) }.exceptionOrNull()
        assertTrue("expected injected write failure", failure != null)
        assertArrayEquals(byteArrayOf(4, 5), repo.loadStrokes(page))
        assertEquals(SavePhase.FAILED, repo.saveState(page).value.phase)
        assertTrue(repo.saveState(page).value.pending)
        assertEquals(lastGood, repo.saveState(page).value.lastGoodGeneration)
    }

    @Test fun staleExplicitStrokeWriteIsRejectedInsideTransaction() = runBlocking {
        val page = repo.addPage(repo.createNotebook("stale stroke", null), PageKind.BLANK)
        val tokenOld = repo.markDirty(page)
        val tokenNew = repo.markDirty(page)

        val newResult = repo.saveStrokes(page, byteArrayOf(8, 8), 2, generation = tokenNew)
        assertTrue(newResult.applied)
        val revision = newResult.revision
        val historyCount = repo.helper.readableDatabase.rawQuery("select count(*) from ink_history where page_id = ?", arrayOf(page)).use { it.moveToFirst(); it.getInt(0) }
        val outboxCount = repo.helper.readableDatabase.rawQuery("select count(*) from outbox", null).use { it.moveToFirst(); it.getInt(0) }

        val oldResult = repo.saveStrokes(page, byteArrayOf(1, 1), 2, generation = tokenOld)

        assertFalse(oldResult.applied)
        assertEquals(byteArrayOf(8, 8).toList(), repo.loadStrokes(page)?.toList())
        assertEquals(revision, repo.helper.readableDatabase.rawQuery("select revision from stroke_batches where page_id = ? and layer = 0", arrayOf(page)).use { it.moveToFirst(); it.getInt(0) })
        assertEquals(historyCount, repo.helper.readableDatabase.rawQuery("select count(*) from ink_history where page_id = ?", arrayOf(page)).use { it.moveToFirst(); it.getInt(0) })
        assertEquals(outboxCount, repo.helper.readableDatabase.rawQuery("select count(*) from outbox", null).use { it.moveToFirst(); it.getInt(0) })
        assertEquals(SavePhase.SAVED, repo.saveState(page).value.phase)
        assertEquals(tokenNew, repo.saveState(page).value.lastGoodGeneration)
    }

    @Test fun staleExplicitImageWriteIsRejectedWithoutReplacingNewGeometry() = runBlocking {
        val page = repo.addPage(repo.createNotebook("stale image", null), PageKind.BLANK)
        val asset = Asset("asset-stale-image", "image", "/tmp/stale-image", 1L, "sha", null, "stale")
        val image = repo.addPageImage(page, asset, 10f, 20f, 30f, 40f)
        val tokenOld = repo.markDirty(page)
        val tokenNew = repo.markDirty(page)
        val newImage = image.copy(xPt = 100f)
        assertTrue(repo.savePageImages(page, listOf(newImage), generation = tokenNew).applied)
        val beforeOutbox = repo.helper.readableDatabase.rawQuery("select count(*) from outbox", null).use { it.moveToFirst(); it.getInt(0) }

        val oldResult = repo.savePageImages(page, listOf(image), generation = tokenOld)

        assertFalse(oldResult.applied)
        assertEquals(100f, repo.pageImages(page).first().single().xPt)
        assertEquals(beforeOutbox, repo.helper.readableDatabase.rawQuery("select count(*) from outbox", null).use { it.moveToFirst(); it.getInt(0) })
    }

    @Test fun staleExplicitTextSnapshotIsRejectedWithoutReplacingNewText() = runBlocking {
        val page = repo.addPage(repo.createNotebook("stale text", null), PageKind.BLANK)
        val tokenOld = repo.markDirty(page)
        val tokenNew = repo.markDirty(page)
        val newer = TextBlock("text-new", page, 1f, 1f, 100f, "auto", "new", 1L)
        val older = newer.copy(content = "old")
        assertTrue(repo.replacePageTextBlocks(page, listOf(newer), generation = tokenNew))

        assertFalse(repo.replacePageTextBlocks(page, listOf(older), generation = tokenOld))
        assertEquals("new", repo.textBlocks(page).first().single().content)
    }

    @Test fun newerDirtyGenerationCannotBeRewoundByOlderWriteStart() {
        val tracker = SaveStateTracker()
        val page = "stale-start"
        val older = tracker.markDirty(page)
        val newer = tracker.markDirty(page)

        assertEquals(newer, tracker.state(page).value.generation)
        assertEquals(older, tracker.begin(page, older))
        assertEquals(newer, tracker.state(page).value.generation)
        assertEquals(SavePhase.DIRTY, tracker.state(page).value.phase)

        tracker.success(page, older)
        assertEquals(SavePhase.DIRTY, tracker.state(page).value.phase)
        assertEquals(newer, tracker.state(page).value.generation)

        tracker.begin(page, newer)
        tracker.success(page, newer)
        assertEquals(SavePhase.SAVED, tracker.state(page).value.phase)
        assertEquals(newer, tracker.state(page).value.lastGoodGeneration)
    }

    @Test fun coordinatorDoesNotLetOlderCompletionClaimNewerSnapshotAndRetryIsExplicit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val writes = mutableListOf<Int>()
        var attempts = 0
        val coordinator = EditorSaveCoordinator(scope, { value: Int ->
            synchronized(writes) { writes += value }
            if (value == 1) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            } else if (++attempts == 1) {
                throw IllegalStateException("temporary disk failure")
            }
        }, debounceMillis = 0)
        coordinator.markDirty(1)
        withTimeout(2_000) { firstStarted.await() }
        coordinator.markDirty(2)
        releaseFirst.complete(Unit)
        withTimeout(2_000) {
            while (coordinator.state.value.phase != SavePhase.FAILED) kotlinx.coroutines.delay(5)
        }
        assertEquals(2L, coordinator.state.value.generation)
        assertTrue(coordinator.retry())
        assertTrue(coordinator.flush())
        assertEquals(SavePhase.SAVED, coordinator.state.value.phase)
        assertEquals(listOf(1, 2, 2), writes)
        scope.cancel()
    }

    @Test fun flushWakesLongDebounceAndWritesLatestSnapshot() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val writes = mutableListOf<Int>()
        val coordinator = EditorSaveCoordinator(scope, { value: Int -> synchronized(writes) { writes += value } }, debounceMillis = 60_000L)

        coordinator.markDirty(1)
        coordinator.markDirty(2)
        assertTrue(withTimeout(1_000) { coordinator.flush() })

        assertEquals(listOf(2), writes)
        assertEquals(SavePhase.SAVED, coordinator.state.value.phase)
        scope.cancel()
    }
}
