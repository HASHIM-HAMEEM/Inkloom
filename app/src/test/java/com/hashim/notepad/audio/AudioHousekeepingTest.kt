package com.hashim.notepad.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioHousekeepingTest {
    private val state = AudioHousekeepingState(true, true, true, true, "account-1")

    @Test fun retentionAndSafetyGuardsExcludeLiveSharedReferencedAndIncomplete() {
        val now = AudioHousekeepingPlanner.DEFAULT_RETENTION_MS + 100_000L
        val candidates = listOf(
            c("old-safe", now - AudioHousekeepingPlanner.DEFAULT_RETENTION_MS - 1),
            c("young", now - 1),
            c("active", now - AudioHousekeepingPlanner.DEFAULT_RETENTION_MS - 1, active = true),
            c("shared", now - AudioHousekeepingPlanner.DEFAULT_RETENTION_MS - 1, shared = true),
            c("referenced", now - AudioHousekeepingPlanner.DEFAULT_RETENTION_MS - 1, referenced = true),
            c("incomplete", now - AudioHousekeepingPlanner.DEFAULT_RETENTION_MS - 1, manifestComplete = false),
        )
        assertEquals(listOf("old-safe"), AudioHousekeepingPlanner.page(state, "owner", now, candidates).recordingIds)
    }

    @Test fun pagesAreStableAndCursorPreventsRepeats() {
        val now = AudioHousekeepingPlanner.DEFAULT_RETENTION_MS + 100_000L
        val candidates = (0..4).map { c("id-$it", now - AudioHousekeepingPlanner.DEFAULT_RETENTION_MS - 1) }
        assertEquals(listOf("id-0", "id-1"), AudioHousekeepingPlanner.page(state, "owner", now, candidates, pageSize = 2).recordingIds)
        assertEquals(listOf("id-2", "id-3"), AudioHousekeepingPlanner.page(state, "owner", now, candidates, afterId = "id-1", pageSize = 2).recordingIds)
        assertEquals(listOf("id-4"), AudioHousekeepingPlanner.page(state, "owner", now, candidates, afterId = "id-3", pageSize = 2).recordingIds)
    }

    @Test fun incompleteSchemaManifestReferencesAuthAndAccountStateFailClosed() {
        val now = AudioHousekeepingPlanner.DEFAULT_RETENTION_MS + 100_000L
        val safe = listOf(c("safe", now - AudioHousekeepingPlanner.DEFAULT_RETENTION_MS - 1))
        listOf(
            state.copy(schemaReady = false), state.copy(manifestReady = false), state.copy(referencesComplete = false),
            state.copy(authenticatedOwner = false), state.copy(accountGeneration = ""),
        ).forEach { assertEquals(emptyList<String>(), AudioHousekeepingPlanner.page(it, "owner", now, safe).recordingIds) }
        assertEquals(emptyList<String>(), AudioHousekeepingPlanner.page(state, "other-owner", now, safe).recordingIds)
    }

    @Test fun interruptedRunCanResumeWithCursorWithoutDeletingAnything() {
        val now = AudioHousekeepingPlanner.DEFAULT_RETENTION_MS + 100_000L
        val candidates = (0..2).map { c("id-$it", now - AudioHousekeepingPlanner.DEFAULT_RETENTION_MS - 1) }
        val first = AudioHousekeepingPlanner.page(state, "owner", now, candidates, pageSize = 1)
        val resumed = AudioHousekeepingPlanner.page(state, "owner", now, candidates, afterId = first.nextAfterId, pageSize = 2)
        assertEquals(listOf("id-1", "id-2"), resumed.recordingIds)
    }

    private fun c(id: String, deletedAt: Long, active: Boolean = false, shared: Boolean = false,
                  referenced: Boolean = false, manifestComplete: Boolean = true) =
        AudioHousekeepingCandidate(id, "owner", deletedAt, active, shared, referenced, manifestComplete)
}
