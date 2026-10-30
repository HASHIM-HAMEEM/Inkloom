package com.hashim.notepad.ui

import com.hashim.notepad.audio.AudioStorageCleanupResult
import com.hashim.notepad.sync.SyncState
import com.hashim.notepad.sync.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountUiPolicyTest {
    @Test
    fun retainedConflictDoesNotClaimAccountIsUpToDate() {
        val status = SyncStatus(SyncState.IDLE, lastSyncAt = 1234L, pending = 0)

        assertEquals("Review retained conflicts", accountSyncHeadline(status.state, null, conflictCount = 1, pending = 0))
        assertEquals("Connected", accountSyncHeadline(status.state, null, conflictCount = 0, pending = 0))
    }

    @Test
    fun queuedChangesDoNotClaimTheAccountIsConnected() {
        assertEquals(
            "Ready to sync",
            accountSyncHeadline(SyncState.IDLE, null, conflictCount = 0, pending = 2),
        )
    }

    @Test
    fun failedAndOfflineSyncActionsTellTheUserHowToRecover() {
        assertEquals(
            "Retry sync · 2 changes waiting",
            accountSyncActionSubtitle(SyncStatus(SyncState.ERROR, pending = 2)),
        )
        assertEquals(
            "Retry when you're back online · 1 change waiting",
            accountSyncActionSubtitle(SyncStatus(SyncState.OFFLINE, pending = 1)),
        )
    }

    @Test
    fun incompleteCleanupCannotBePresentedAsSuccess() {
        val outcome = audioCleanupOutcomeMessage(
            AudioStorageCleanupResult(removedObjects = 2, skippedRecordings = 1, complete = false, message = "Run cleanup again after sync"),
        )

        assertFalse(outcome.complete)
        assertTrue(outcome.text.startsWith("Cloud cleanup incomplete."))
        assertTrue("Removed 2 old cloud audio segments." in outcome.text)
    }

    @Test
    fun completeCleanupKeepsLocalFileSafetyCopyInSuccessMessage() {
        val outcome = audioCleanupOutcomeMessage(
            AudioStorageCleanupResult(removedObjects = 1, skippedRecordings = 0, complete = true),
        )

        assertTrue(outcome.complete)
        assertEquals("Removed 1 old cloud audio segment. Local files kept.", outcome.text)
    }
}
