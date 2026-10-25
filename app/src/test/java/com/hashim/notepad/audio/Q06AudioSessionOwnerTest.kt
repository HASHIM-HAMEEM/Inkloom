package com.hashim.notepad.audio

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests the actual owner seam used by AudioRecordingService; no microphone or codec is assumed. */
class Q06AudioSessionOwnerTest {
    @Test
    fun sameSessionStartIsIdempotentButAnotherNotebookIsRejected() {
        val owner = AudioSessionOwner()

        assertEquals(
            AudioSessionOwner.StartResult.CLAIMED,
            owner.tryClaim("recording-a", "notebook-a"),
        )
        assertEquals(
            AudioSessionOwner.StartResult.ALREADY_OWNED,
            owner.tryClaim("recording-a", "notebook-a"),
        )
        assertEquals(
            AudioSessionOwner.StartResult.REJECTED,
            owner.tryClaim("recording-b", "notebook-b"),
        )
        assertEquals(
            AudioSessionOwner.Session("recording-a", "notebook-a"),
            owner.current(),
        )
    }

    @Test
    fun lateCleanupCannotClearAnewerOwner() {
        val owner = AudioSessionOwner()
        owner.tryClaim("recording-a", "notebook-a")
        assertTrue(owner.release("recording-a"))
        owner.tryClaim("recording-b", "notebook-b")

        assertFalse(owner.release("recording-a"))
        assertEquals("recording-b", owner.current()?.recordingId)
    }

    @Test
    fun concurrentDifferentNotebookClaimsHaveExactlyOneWinner() {
        val owner = AudioSessionOwner()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = pool.invokeAll(
                listOf(
                    Callable { owner.tryClaim("recording-a", "notebook-a") },
                    Callable { owner.tryClaim("recording-b", "notebook-b") },
                ),
            ).map { it.get() }

            assertEquals(1, results.count { it == AudioSessionOwner.StartResult.CLAIMED })
            assertEquals(1, results.count { it == AudioSessionOwner.StartResult.REJECTED })
            assertTrue(
                owner.current()?.recordingId == "recording-a" ||
                    owner.current()?.recordingId == "recording-b",
            )
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun releaseOfUnknownSessionLeavesOwnerEmpty() {
        val owner = AudioSessionOwner()

        assertFalse(owner.release("missing"))
        assertNull(owner.current())
    }
}
