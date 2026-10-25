package com.hashim.notepad.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * The durable-write lifecycle exposed to the editor. DIRTY means a snapshot is waiting to be
 * written; SAVING is emitted only while the write is executing; SAVED follows a completed commit.
 */
enum class SavePhase { CLEAN, DIRTY, SAVING, SAVED, FAILED }

data class SaveState(
    val pageId: String,
    val phase: SavePhase = SavePhase.CLEAN,
    val generation: Long = 0L,
    val pending: Boolean = false,
    val lastGoodGeneration: Long = 0L,
    val errorMessage: String? = null,
    val completedAt: Long? = null,
)

data class SaveWriteResult(
    val pageId: String,
    val generation: Long,
    val revision: Int? = null,
    /** False when an explicit token was already superseded; no durable rows were changed. */
    val applied: Boolean = true,
)

/** Small synchronized tracker so repository writes and UI coordinators share one generation contract. */
internal class SaveStateTracker {
    private val states = mutableMapOf<String, MutableStateFlow<SaveState>>()
    private val generations = mutableMapOf<String, Long>()
    private val writeLocks = mutableMapOf<String, Any>()

    fun state(pageId: String): StateFlow<SaveState> = synchronized(this) {
        states.getOrPut(pageId) { MutableStateFlow(SaveState(pageId)) }
    }

    fun markDirty(pageId: String): Long = synchronized(this) {
        val generation = nextGeneration(pageId)
        val current = states.getOrPut(pageId) { MutableStateFlow(SaveState(pageId)) }.value
        states.getValue(pageId).value = current.copy(
            phase = SavePhase.DIRTY,
            generation = generation,
            pending = true,
            errorMessage = null,
        )
        generation
    }

    fun begin(pageId: String, requestedGeneration: Long?): Long = synchronized(this) {
        val flow = states.getOrPut(pageId) { MutableStateFlow(SaveState(pageId)) }
        val generation = requestedGeneration ?: nextGeneration(pageId)
        generations[pageId] = max(generations[pageId] ?: 0L, generation)
        // A write can start after a newer edit has already marked the page dirty.  Do not
        // rewind the visible generation to the older write: its eventual success/failure must
        // be ignored by success()/failure() because the newer snapshot is still authoritative.
        if (requestedGeneration != null && generation < flow.value.generation) return@synchronized generation
        flow.value = flow.value.copy(
            phase = SavePhase.SAVING,
            generation = generation,
            pending = true,
            errorMessage = null,
        )
        generation
    }

    /** Latest generation known to this process. The value is read under the same monitor used by
     * markDirty()/begin(), so a repository transaction can make its stale-write decision safely. */
    fun currentGeneration(pageId: String): Long = synchronized(this) {
        currentGenerationLocked(pageId)
    }

    /**
     * Serializes durable writes per page, but does not hold the state/UI monitor across disk IO.
     * A newer dirty generation can arrive during an older commit; its later writer is serialized
     * after that commit, and the older completion cannot claim the new edit is saved.
     */
    internal fun <T> withSerializedWrite(
        pageId: String,
        requestedGeneration: Long?,
        block: () -> T,
    ): T? {
        val writeLock = synchronized(this) { writeLocks.getOrPut(pageId) { Any() } }
        return synchronized(writeLock) {
            val isCurrent = synchronized(this) {
                requestedGeneration == null || currentGenerationLocked(pageId) == requestedGeneration
            }
            if (!isCurrent) null else block()
        }
    }

    private fun currentGenerationLocked(pageId: String): Long = max(
        generations[pageId] ?: 0L,
        states[pageId]?.value?.generation ?: 0L,
    )

    fun success(pageId: String, generation: Long, completedAt: Long = System.currentTimeMillis()) = synchronized(this) {
        val flow = states.getOrPut(pageId) { MutableStateFlow(SaveState(pageId)) }
        if (flow.value.generation != generation) return@synchronized
        flow.value = flow.value.copy(
            phase = SavePhase.SAVED,
            generation = generation,
            pending = false,
            lastGoodGeneration = generation,
            errorMessage = null,
            completedAt = completedAt,
        )
    }

    fun failure(pageId: String, generation: Long, error: Throwable) = synchronized(this) {
        val flow = states.getOrPut(pageId) { MutableStateFlow(SaveState(pageId)) }
        if (flow.value.generation != generation) return@synchronized
        // The last successful database row is intentionally untouched. The caller may retry the
        // still-pending snapshot through EditorSaveCoordinator.
        flow.value = flow.value.copy(
            phase = SavePhase.FAILED,
            generation = generation,
            pending = true,
            errorMessage = error.message ?: error::class.java.simpleName,
        )
    }

    private fun nextGeneration(pageId: String): Long {
        val next = (generations[pageId] ?: 0L) + 1L
        generations[pageId] = next
        return next
    }
}

/**
 * Serializes debounced editor snapshots without allowing an older completion to claim the latest
 * snapshot is saved. A failed snapshot stays pending until retry() or a newer markDirty() call.
 * [write] is run NonCancellable so cancellation cannot cut a SQLite/file commit in half.
 */
class EditorSaveCoordinator<T>(
    private val scope: CoroutineScope,
    private val write: suspend (T) -> Unit,
    private val debounceMillis: Long = 600L,
) {
    private data class Pending<T>(val generation: Long, val snapshot: T, val dirtyAt: Long)

    private val _state = MutableStateFlow(EditorSaveCoordinatorState())
    val state: StateFlow<EditorSaveCoordinatorState> = _state
    private val lock = Any()
    private var generation = 0L
    private var pending: Pending<T>? = null
    private var worker: Job? = null
    private var flushRequested = false
    /** A conflated wake signal interrupts debounce without cancelling an in-flight commit. */
    private val workerWakeups = Channel<Unit>(Channel.CONFLATED)

    /** Records the newest in-memory snapshot before debounce begins. */
    fun markDirty(snapshot: T): Long = synchronized(lock) {
        val next = ++generation
        pending = Pending(next, snapshot, System.currentTimeMillis())
        _state.value = _state.value.copy(
            phase = SavePhase.DIRTY,
            generation = next,
            pending = true,
            errorMessage = null,
        )
        ensureWorkerLocked()
        next
    }

    /** Reattempts the last failed snapshot; no-op when there is no pending snapshot. */
    fun retry(): Boolean = synchronized(lock) {
        if (pending == null) return false
        val wasActive = worker?.isActive == true
        flushRequested = true
        _state.value = _state.value.copy(phase = SavePhase.DIRTY, pending = true, errorMessage = null)
        ensureWorkerLocked()
        if (wasActive) workerWakeups.trySend(Unit)
        true
    }

    /** Drops snapshots invalidated by a page/version reload; an in-flight durable write is allowed
     * to finish, but its completion cannot clear or replace a newer pending snapshot. */
    fun invalidate() = synchronized(lock) {
        ++generation
        pending = null
        flushRequested = false
        _state.value = _state.value.copy(
            phase = SavePhase.CLEAN,
            generation = generation,
            pending = false,
            errorMessage = null,
        )
    }

    /** Flushes the newest snapshot and waits for a completed write or a durable failure. */
    suspend fun flush(): Boolean {
        while (true) {
            val job = synchronized(lock) {
                if (pending == null) return _state.value.phase == SavePhase.SAVED || _state.value.phase == SavePhase.CLEAN
                val wasActive = worker?.isActive == true
                flushRequested = true
                ensureWorkerLocked()
                if (wasActive) workerWakeups.trySend(Unit)
                worker
            }
            job?.join()
            synchronized(lock) {
                if (pending == null) return _state.value.phase == SavePhase.SAVED
                if (worker == null && _state.value.phase == SavePhase.FAILED) return false
            }
        }
    }

    /** Stops scheduling new work. Call flush() first from a lifecycle owner when possible. */
    fun cancel() = synchronized(lock) {
        worker?.cancel()
        worker = null
        while (workerWakeups.tryReceive().isSuccess) Unit
    }

    private fun ensureWorkerLocked() {
        if (worker?.isActive == true) return
        worker = scope.launchSaveWorker()
    }

    private fun CoroutineScope.launchSaveWorker(): Job = launch {
        while (true) {
            val item = synchronized(lock) {
                val current = pending ?: run { worker = null; return@launch }
                val wait = if (flushRequested) 0L else max(0L, debounceMillis - (System.currentTimeMillis() - current.dirtyAt))
                flushRequested = false
                current to wait
            }
            if (item.second > 0L) {
                // Unlike delay(), this can be interrupted by flush()/retry() while leaving the
                // NonCancellable IO section below untouched once a commit has started.
                withTimeoutOrNull(item.second) { workerWakeups.receive() }
            }
            val current = synchronized(lock) { pending }
            if (current == null) continue
            _state.value = _state.value.copy(phase = SavePhase.SAVING, generation = current.generation, pending = true, errorMessage = null)
            val result = runCatching { withContext(NonCancellable + Dispatchers.IO) { write(current.snapshot) } }
            synchronized(lock) {
                val newest = pending
                if (result.isSuccess && newest?.generation == current.generation) {
                    pending = null
                    _state.value = _state.value.copy(
                        phase = SavePhase.SAVED,
                        generation = current.generation,
                        pending = false,
                        lastGoodGeneration = current.generation,
                        errorMessage = null,
                        completedAt = System.currentTimeMillis(),
                    )
                    worker = null
                    return@launch
                }
                if (result.isFailure && newest?.generation == current.generation) {
                    _state.value = _state.value.copy(
                        phase = SavePhase.FAILED,
                        generation = current.generation,
                        pending = true,
                        errorMessage = result.exceptionOrNull()?.message ?: "Save failed",
                    )
                    worker = null
                    return@launch
                }
                // A newer snapshot exists. Its state remains pending; the old completion/failure
                // is deliberately not surfaced as the result of the newer edit.
            }
        }
    }
}

/** Returned by the share flow when durable editor state could not be made current. */
class EditorSaveRequiredException : IllegalStateException(
    "The latest editor changes could not be saved; export was not started.",
)

/**
 * Export gate used by EditorScreen. Export is deliberately not invoked after a failed flush, so a
 * previously durable row can never be presented as if it represented the current editor.
 */
suspend fun <T> awaitEditorSaveBeforeExport(
    flush: suspend () -> Boolean,
    export: suspend () -> T,
): Result<T> {
    if (!flush()) return Result.failure(EditorSaveRequiredException())
    return try {
        Result.success(export())
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        Result.failure(failure)
    }
}

data class EditorSaveCoordinatorState(
    val phase: SavePhase = SavePhase.CLEAN,
    val generation: Long = 0L,
    val pending: Boolean = false,
    val lastGoodGeneration: Long = 0L,
    val errorMessage: String? = null,
    val completedAt: Long? = null,
)
