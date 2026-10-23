package com.hashim.notepad.audio

/** Pure timing contract shared by the encoder and host tests; timestamps are encoded PTS values. */
internal object AudioSegmentTiming {
    fun rebasePtsUs(rawPtsUs: Long, firstRawPtsUs: Long): Long =
        (rawPtsUs - firstRawPtsUs).coerceAtLeast(0L)

    fun shouldRotate(firstPtsUs: Long, currentPtsUs: Long, segmentLengthMs: Long = AudioRecordingQuality.SEGMENT_LENGTH_MS): Boolean =
        firstPtsUs >= 0L && currentPtsUs >= firstPtsUs && currentPtsUs - firstPtsUs >= segmentLengthMs * 1_000L

    fun durationMs(firstPtsUs: Long, lastPtsUs: Long, codecFrameMs: Long = 23L): Long =
        ((lastPtsUs - firstPtsUs).coerceAtLeast(0L) / 1_000L + codecFrameMs).coerceAtLeast(1L)
}
