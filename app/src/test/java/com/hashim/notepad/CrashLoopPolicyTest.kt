package com.hashim.notepad

import com.hashim.notepad.CrashLoopPolicy.LaunchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLoopPolicyTest {
    private val clean = LaunchState(launchOpen = false, consecutiveEarlyDeaths = 0, syncActiveAtDeath = false, syncCrashes = 0)

    /** Simulates: activity starts (marker opens), then the process dies before stopping or stabilising. */
    private fun dieEarly(s: LaunchState) = s.copy(launchOpen = true)

    @Test fun normalLaunchIsNotSafeMode() {
        val d = CrashLoopPolicy.onLaunch(clean)
        assertFalse(d.safeMode)
        assertFalse(d.pauseAutoSync)
        assertFalse("marker opens only when an activity starts", d.next.launchOpen)
    }

    @Test fun oneEarlyDeathIsToleratedTwoEnterSafeMode() {
        val first = CrashLoopPolicy.onLaunch(dieEarly(clean))
        assertFalse(first.safeMode)
        assertEquals(1, first.next.consecutiveEarlyDeaths)
        val second = CrashLoopPolicy.onLaunch(dieEarly(first.next))
        assertTrue(second.safeMode)
        assertTrue(second.pauseAutoSync)
    }

    @Test fun stableLaunchResetsTheCount() {
        val first = CrashLoopPolicy.onLaunch(dieEarly(clean))
        val stable = CrashLoopPolicy.onStable(dieEarly(first.next))
        val next = CrashLoopPolicy.onLaunch(stable)
        assertEquals(0, next.next.consecutiveEarlyDeaths)
        assertFalse(next.safeMode)
    }

    @Test fun backgroundOnlyProcessDeathIsNotCounted() {
        // A WorkManager-started process never opens the marker, so its later reclamation is not a crash.
        val afterBackground = CrashLoopPolicy.onLaunch(CrashLoopPolicy.onLaunch(clean).next)
        assertEquals(0, afterBackground.next.consecutiveEarlyDeaths)
        assertFalse(afterBackground.safeMode)
    }

    @Test fun deathDuringSyncCountsEvenAfterTheLaunchWasStable() {
        val syncing = clean.copy(syncActiveAtDeath = true) // stable launch, then died mid-sync
        val first = CrashLoopPolicy.onLaunch(syncing)
        assertTrue(first.previousDiedDuringSync)
        assertFalse(first.pauseAutoSync)
        val second = CrashLoopPolicy.onLaunch(first.next.copy(syncActiveAtDeath = true))
        assertTrue("sync keeps dying: pause background sync", second.pauseAutoSync)
        assertFalse("the app itself is usable, so no safe mode", second.safeMode)
    }

    @Test fun finishedSyncClearsSyncCrashes() {
        val first = CrashLoopPolicy.onLaunch(clean.copy(syncActiveAtDeath = true))
        val done = CrashLoopPolicy.onSyncCompleted(first.next.copy(syncActiveAtDeath = true))
        assertEquals(0, done.syncCrashes)
        assertFalse(done.syncActiveAtDeath)
        assertFalse(CrashLoopPolicy.onLaunch(done).pauseAutoSync)
    }
}
