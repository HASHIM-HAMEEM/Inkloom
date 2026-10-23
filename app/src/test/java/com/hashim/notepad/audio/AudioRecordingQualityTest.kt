package com.hashim.notepad.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRecordingQualityTest {
    @Test fun speechUsesHalfTheHighQualityPayload() {
        val hourMs = 3_600_000L
        assertEquals(21_600_000L, AudioRecordingQuality.SPEECH.estimatedBytes(hourMs))
        assertEquals(43_200_000L, AudioRecordingQuality.HIGH.estimatedBytes(hourMs))
        assertEquals(1, AudioRecordingQuality.SPEECH.channels)
        assertEquals(24_000, AudioRecordingQuality.SPEECH.sampleRate)
    }

    @Test fun longLecturesExceedTotal50MbWithoutExceedingThePerObjectLimit() {
        val lectureMs = 3 * 3_600_000L
        val count = lectureMs / AudioRecordingQuality.SEGMENT_LENGTH_MS
        assertEquals(360L, count)
        for (quality in AudioRecordingQuality.entries) {
            assertTrue(quality.estimatedBytes(lectureMs) > 50_000_000L)
            // A segment plus conservative 32 KB header/encryption allowance is below even 1 MB.
            assertTrue(quality.estimatedBytes(AudioRecordingQuality.SEGMENT_LENGTH_MS) + 32_768 < 1_000_000)
        }
    }

    @Test fun unknownOrMissingPreferencesUseSpeechAndHighQualityRemainsSelectable() {
        assertEquals(AudioRecordingQuality.SPEECH, AudioRecordingQuality.fromStored(null))
        assertEquals(AudioRecordingQuality.SPEECH, AudioRecordingQuality.fromStored("invalid"))
        assertEquals(AudioRecordingQuality.HIGH, AudioRecordingQuality.fromStored("HIGH"))
        assertEquals(0L, AudioRecordingQuality.SPEECH.estimatedBytes(-10))
    }
}
