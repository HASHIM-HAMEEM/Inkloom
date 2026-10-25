package com.hashim.notepad.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveStateNonblockingTest {
    @Test
    fun markingNewEditsDoesNotWaitForDurableIoAndOldCompletionCannotClaimThemSaved() {
        val tracker = SaveStateTracker()
        val oldGeneration = tracker.markDirty("page")
        val enteredWrite = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val writer = Executors.newSingleThreadExecutor()
        val ui = Executors.newSingleThreadExecutor()
        try {
            val write = writer.submit<Boolean> {
                tracker.withSerializedWrite("page", oldGeneration) {
                    enteredWrite.countDown()
                    check(releaseWrite.await(5, TimeUnit.SECONDS))
                    true
                } ?: false
            }
            assertTrue(enteredWrite.await(2, TimeUnit.SECONDS))
            // The deliberate IO block is not released until after marking the new edit.
            val newGeneration = ui.submit<Long> { tracker.markDirty("page") }.get(1, TimeUnit.SECONDS)
            assertTrue(newGeneration > oldGeneration)
            assertEquals(SavePhase.DIRTY, tracker.state("page").value.phase)
            releaseWrite.countDown()
            assertTrue(write.get(2, TimeUnit.SECONDS))
            tracker.success("page", oldGeneration)
            assertEquals(newGeneration, tracker.state("page").value.generation)
            assertEquals(SavePhase.DIRTY, tracker.state("page").value.phase)
        } finally {
            releaseWrite.countDown()
            writer.shutdownNow()
            ui.shutdownNow()
        }
    }
}
