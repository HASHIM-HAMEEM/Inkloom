package com.hashim.notepad.audio

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioSegmentNamingTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun emptyRecordingStartsAtZero() {
        assertEquals(0, nextAudioSegmentIndex(temp.newFolder()))
    }
    @Test fun codecFallbackDoesNotReuseCompletedSegmentNames() {
        val directory = temp.newFolder()
        val bytes = byteArrayOf(1, 2, 3, 4)
        val completed = java.io.File(directory, "segment-0000.m4a").apply { writeBytes(bytes) }
        java.io.File(directory, "segment-0001.m4a").writeBytes(byteArrayOf(8, 9))
        assertEquals(2, nextAudioSegmentIndex(directory, minimum = 0))
        assertArrayEquals(bytes, completed.readBytes())
    }
    @Test fun unfinishedFilesAndHolesDoNotCollide() {
        val directory = temp.newFolder()
        java.io.File(directory, "segment-0007.m4a.tmp").writeBytes(byteArrayOf(1))
        assertEquals(8, nextAudioSegmentIndex(directory, 2))
        assertEquals(12, nextAudioSegmentIndex(directory, 12))
    }
    @Test fun unrelatedFilesDoNotAffectTheSegmentCounter() {
        val directory = temp.newFolder()
        java.io.File(directory, "other-9999.m4a").writeBytes(byteArrayOf(1))
        assertEquals(0, nextAudioSegmentIndex(directory))
    }
}
