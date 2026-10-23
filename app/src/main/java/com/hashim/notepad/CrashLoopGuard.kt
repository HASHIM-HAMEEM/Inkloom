package com.hashim.notepad

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Pure decision logic for crash-loop detection, kept free of Android types so it is unit-testable.
 *
 * A launch is "open" from the moment an activity starts until the app either reaches the background normally or has
 * stayed in the foreground for [STABLE_AFTER_MS]. A process that dies while a launch is open (Java
 * crash, native crash, ANR kill, out-of-memory kill) leaves the marker behind, so the next launch can
 * count it — this works even for crashes the Java uncaught-exception handler never sees.
 */
internal object CrashLoopPolicy {
    const val STABLE_AFTER_MS = 20_000L

    /** Consecutive early deaths after which the app starts in safe mode. */
    const val SAFE_MODE_THRESHOLD = 2

    data class LaunchState(
        val launchOpen: Boolean,
        val consecutiveEarlyDeaths: Int,
        val syncActiveAtDeath: Boolean,
        val syncCrashes: Int,
    )

    data class Decision(
        val next: LaunchState,
        val safeMode: Boolean,
        /** True when the previous process died while a sync pass was running. */
        val previousDiedDuringSync: Boolean,
        /** Auto-sync should stay paused because sync itself keeps dying. */
        val pauseAutoSync: Boolean,
    )

    fun onLaunch(previous: LaunchState): Decision {
        val diedEarly = previous.launchOpen
        val deaths = if (diedEarly) previous.consecutiveEarlyDeaths + 1 else 0
        // The sync flag is set for the duration of a pass and cleared in a finally block, so if it is
        // still set the previous process died mid-sync, however long after launch that was.
        val diedDuringSync = previous.syncActiveAtDeath
        val syncCrashes = when {
            diedDuringSync -> previous.syncCrashes + 1
            else -> previous.syncCrashes
        }
        val safeMode = deaths >= SAFE_MODE_THRESHOLD
        return Decision(
            // The marker is re-opened only when an activity starts: a process started in the background
            // (for example by WorkManager) and later reclaimed by Android is not a crash.
            next = LaunchState(launchOpen = false, consecutiveEarlyDeaths = deaths, syncActiveAtDeath = false, syncCrashes = syncCrashes),
            safeMode = safeMode,
            previousDiedDuringSync = diedDuringSync,
            pauseAutoSync = safeMode || syncCrashes >= SAFE_MODE_THRESHOLD,
        )
    }

    /** The launch reached the background or stayed up long enough: it was not a crash loop. */
    fun onStable(state: LaunchState): LaunchState = state.copy(launchOpen = false, consecutiveEarlyDeaths = 0)

    /** A sync pass finished (successfully or with a handled error), so sync is not what is crashing. */
    fun onSyncCompleted(state: LaunchState): LaunchState = state.copy(syncActiveAtDeath = false, syncCrashes = 0)
}

/**
 * Process-wide holder of the crash-loop state. Writes use commit() because the process may die right
 * after; a lost write would hide exactly the crash this class exists to detect.
 */
object CrashLoopGuard {
    private const val PREFS = "notepad.crashloop"
    private const val OPEN = "launch_open"
    private const val DEATHS = "early_deaths"
    private const val SYNC_ACTIVE = "sync_active"
    private const val SYNC_CRASHES = "sync_crashes"

    data class Status(val safeMode: Boolean = false, val autoSyncPaused: Boolean = false, val diedDuringSync: Boolean = false)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    @Volatile private var prefs: SharedPreferences? = null

    /** Call once from Application.onCreate. */
    fun onProcessStart(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val decision = CrashLoopPolicy.onLaunch(read(p))
        write(p, decision.next)
        _status.value = Status(
            safeMode = decision.safeMode,
            autoSyncPaused = decision.pauseAutoSync,
            diedDuringSync = decision.previousDiedDuringSync,
        )
    }

    fun markStable() {
        val p = prefs ?: return
        val state = read(p)
        if (!state.launchOpen && state.consecutiveEarlyDeaths == 0) return
        write(p, CrashLoopPolicy.onStable(state))
    }

    /** Re-arms detection when the app returns to the foreground after a normal stop. */
    fun markForeground() {
        val p = prefs ?: return
        val state = read(p)
        if (!state.launchOpen) write(p, state.copy(launchOpen = true))
    }

    fun onSyncStarted() {
        val p = prefs ?: return
        write(p, read(p).copy(syncActiveAtDeath = true))
    }

    fun onSyncFinished() {
        val p = prefs ?: return
        write(p, CrashLoopPolicy.onSyncCompleted(read(p)))
        if (_status.value.autoSyncPaused && !_status.value.safeMode) _status.value = _status.value.copy(autoSyncPaused = false)
    }

    /** The user chose to turn sync and previews back on. */
    fun leaveSafeMode() {
        val p = prefs ?: return
        val state = read(p)
        write(p, state.copy(consecutiveEarlyDeaths = 0, syncCrashes = 0))
        _status.value = Status()
    }

    /** Screenshot and UI tests render safe mode without simulating real crashes. */
    @androidx.annotation.VisibleForTesting
    internal fun setStatusForTest(status: Status) { _status.value = status }

    val autoSyncAllowed: Boolean get() = !_status.value.autoSyncPaused
    val pdfPreviewsAllowed: Boolean get() = !_status.value.safeMode

    private fun read(p: SharedPreferences) = CrashLoopPolicy.LaunchState(
        launchOpen = p.getBoolean(OPEN, false),
        consecutiveEarlyDeaths = p.getInt(DEATHS, 0),
        syncActiveAtDeath = p.getBoolean(SYNC_ACTIVE, false),
        syncCrashes = p.getInt(SYNC_CRASHES, 0),
    )

    private fun write(p: SharedPreferences, s: CrashLoopPolicy.LaunchState) {
        p.edit()
            .putBoolean(OPEN, s.launchOpen)
            .putInt(DEATHS, s.consecutiveEarlyDeaths)
            .putBoolean(SYNC_ACTIVE, s.syncActiveAtDeath)
            .putInt(SYNC_CRASHES, s.syncCrashes)
            .commit()
    }
}
