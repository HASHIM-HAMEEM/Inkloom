package com.hashim.notepad.audio

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioSegmentFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun originalBasenamesResolveInsideTheRecordingDirectory() {
        val files = temporary.newFolder("files")
        assertEquals(File(files, "audio/recording-1/segment-0000.m4a").canonicalFile,
            AudioSegmentFiles.resolve(files, "recording-1", "segment-0000.m4a"))
    }

    @Test fun syncedAssetsResolveAsAbsolutePaths() {
        val files = temporary.newFolder("files")
        val asset = File(files, "assets/asset-1.audio")
        assertEquals(asset.canonicalFile, AudioSegmentFiles.resolve(files, "recording-1", asset.absolutePath))
    }

    @Test fun originalAbsolutePathsRemainSupported() {
        val files = temporary.newFolder("files")
        val segment = File(files, "audio/recording-1/segment-0000.m4a")
        assertEquals(segment.canonicalFile, AudioSegmentFiles.resolve(files, "recording-1", segment.absolutePath))
    }

    @Test fun traversalOtherRecordingsAndOutsideFilesAreRejected() {
        val files = temporary.newFolder("files")
        assertNull(AudioSegmentFiles.resolve(files, "recording-1", "../../private.txt"))
        assertNull(AudioSegmentFiles.resolve(files, "recording-1", File(files, "audio/recording-2/segment.m4a").absolutePath))
        assertNull(AudioSegmentFiles.resolve(files, "recording-1", File(files, "../outside.m4a").absolutePath))
        assertNull(AudioSegmentFiles.resolve(files, "../../outside", "segment.m4a"))
        assertNull(AudioSegmentFiles.resolve(files, "recording-1", ""))
    }
}
