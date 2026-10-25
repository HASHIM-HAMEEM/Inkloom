package com.hashim.notepad.ui

import com.hashim.notepad.data.SavePhase
import com.hashim.notepad.data.SaveState
import com.hashim.notepad.sync.SyncState
import com.hashim.notepad.sync.SyncStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class SaveStatusIndicatorTest {
    @Test fun labelsDistinguishPendingSavingSavedAndFailureRetry() {
        assertEquals("Save pending", saveStatusLabel(SavePhase.DIRTY, pending = true))
        assertEquals("Saving…", saveStatusLabel(SavePhase.SAVING))
        assertEquals("Saved", saveStatusLabel(SavePhase.SAVED))
        assertEquals("Save failed · Retry", saveStatusLabel(SavePhase.FAILED, pending = true))
    }

    @Test fun cachedUpToDateCannotClaimSyncedAfterNewerLocalSave() {
        val local = SaveState("page", phase = SavePhase.SAVED, completedAt = 2_000L)
        val cached = SyncStatus(SyncState.IDLE, lastSyncAt = 1_000L, pending = 0)
        assertEquals("Saved on device · Pending sync", combinedSaveStatusLabel(local, cached))
        assertEquals(
            "Save pending · Pending sync",
            combinedSaveStatusLabel(local.copy(phase = SavePhase.DIRTY, pending = true), cached),
        )
        assertEquals(
            "Saving… · Pending sync",
            combinedSaveStatusLabel(local.copy(phase = SavePhase.SAVING, pending = true), cached),
        )
    }

    @Test fun unknownLocalCompletionCannotClaimSyncedFromACachedConfirmation() {
        val local = SaveState("page", phase = SavePhase.SAVED, completedAt = null)
        val idle = SyncStatus(SyncState.IDLE, lastSyncAt = 9_000L, pending = 0)
        assertEquals("Pending sync", syncStatusLabel(idle, localCompletedAt = null))
        assertEquals("Saved on device · Pending sync", combinedSaveStatusLabel(local, idle))
        assertEquals("Saved · 2/3", compactSaveStatusLabel(local, idle, pageLabel = "Page 2 of 3"))
    }

    @Test fun syncedRequiresIdleNonzeroFreshConfirmation() {
        val local = SaveState("page", phase = SavePhase.SAVED, completedAt = 1_000L)
        assertEquals(
            "Saved on device · Synced",
            combinedSaveStatusLabel(local, SyncStatus(SyncState.IDLE, lastSyncAt = 1_000L)),
        )
        assertEquals(
            "Saved on device · Pending sync",
            combinedSaveStatusLabel(local, SyncStatus(SyncState.IDLE, lastSyncAt = 0L)),
        )
        assertEquals(
            "Saved on device · Signed out",
            combinedSaveStatusLabel(local, SyncStatus(SyncState.SIGNED_OUT, lastSyncAt = 9_000L)),
        )
    }
}
