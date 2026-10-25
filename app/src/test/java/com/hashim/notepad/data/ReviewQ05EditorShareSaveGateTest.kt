package com.hashim.notepad.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewQ05EditorShareSaveGateTest {
    private data class Aggregate(
        val strokeCount: Int,
        val imageCount: Int,
        val text: String,
    )

    @Test
    fun failedSaveDoesNotInvokeExportOrOfferAStaleResult() = runBlocking {
        var exportInvocations = 0
        val result = awaitEditorSaveBeforeExport(
            flush = { false },
            export = {
                exportInvocations++
                "stale-output"
            },
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is EditorSaveRequiredException)
        assertEquals(0, exportInvocations)
    }

    @Test
    fun gateWaitsForLatestAggregateGenerationBeforeStartingExport() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val writes = mutableListOf<Aggregate>()
        val coordinator = EditorSaveCoordinator(scope, { snapshot: Aggregate ->
            synchronized(writes) { writes += snapshot }
            if (snapshot.text == "before-undo") {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
        }, debounceMillis = 0L)
        coordinator.markDirty(Aggregate(1, 0, "before-undo"))
        withTimeout(2_000) { firstStarted.await() }
        // This represents the production surface's undo/redo aggregate callback arriving while the
        // earlier save is still in flight.
        coordinator.markDirty(Aggregate(0, 1, "after-redo"))
        releaseFirst.complete(Unit)

        val result = awaitEditorSaveBeforeExport(
            flush = { coordinator.flush() },
            export = {
                synchronized(writes) {
                    assertEquals(listOf("before-undo", "after-redo"), writes.map { it.text })
                }
                "current-output"
            },
        )

        assertTrue(result.isSuccess)
        assertEquals("current-output", result.getOrNull())
        assertEquals(SavePhase.SAVED, coordinator.state.value.phase)
        assertFalse(coordinator.state.value.pending)
        scope.cancel()
    }

    @Test
    fun retryableCoordinatorFailureStillBlocksExportUntilExplicitRetrySucceeds() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var attempts = 0
        val coordinator = EditorSaveCoordinator(scope, { _: Aggregate ->
            if (++attempts == 1) throw IllegalStateException("temporary save failure")
        }, debounceMillis = 0L)
        coordinator.markDirty(Aggregate(1, 1, "latest"))
        var exportInvocations = 0
        val first = awaitEditorSaveBeforeExport(
            flush = { coordinator.flush() },
            export = { exportInvocations++ },
        )
        assertTrue(first.isFailure)
        assertEquals(0, exportInvocations)
        assertTrue(coordinator.state.value.pending)

        assertTrue(coordinator.retry())
        val second = awaitEditorSaveBeforeExport(
            flush = { coordinator.flush() },
            export = { exportInvocations++; "after-retry" },
        )
        assertTrue(second.isSuccess)
        assertEquals(1, exportInvocations)
        scope.cancel()
    }
}
