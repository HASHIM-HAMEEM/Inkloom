package com.hashim.notepad.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class AudioSegmentTimingTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun rotationOccursAtBoundaryButNotBefore() {
        assertFalse(AudioSegmentTiming.shouldRotate(0, 29_999_000))
        assertTrue(AudioSegmentTiming.shouldRotate(0, 30_000_000))
        assertTrue(AudioSegmentTiming.shouldRotate(5_000_000, 35_000_000))
    }

    @Test fun eachSegmentStartsAtZeroEvenWhenCodecPtsAreContinuous() {
        assertEquals(0L, AudioSegmentTiming.rebasePtsUs(3_000_000L, 3_000_000L))
        assertEquals(23_000L, AudioSegmentTiming.rebasePtsUs(3_023_000L, 3_000_000L))
        assertEquals(0L, AudioSegmentTiming.rebasePtsUs(2_999_000L, 3_000_000L))
    }

    @Test fun finalizationAddsOneCodecFrameAndNeverNegativeDuration() {
        assertEquals(23L, AudioSegmentTiming.durationMs(20_000, 20_000))
        assertEquals(11_022L, AudioSegmentTiming.durationMs(1_000, 11_000_000))
        assertEquals(23L, AudioSegmentTiming.durationMs(9_000, 1_000))
    }

    @Test fun interruptedTempFileRecoveryLeavesActiveRecordingAlone() {
        val root = temporary.newFolder("audio")
        val active = File(root, "active").apply { mkdirs() }
        val interrupted = File(root, "interrupted").apply { mkdirs() }
        File(active, "segment-0000.m4a.tmp").writeText("active")
        File(interrupted, "segment-0001.m4a.tmp").writeText("stale")
        AudioFileRecovery.deleteInterruptedTempFiles(root, "active")
        assertTrue(File(active, "segment-0000.m4a.tmp").exists())
        assertFalse(File(interrupted, "segment-0001.m4a.tmp").exists())
    }
}
