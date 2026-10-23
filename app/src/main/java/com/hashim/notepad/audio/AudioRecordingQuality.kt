package com.hashim.notepad.audio

/** AAC/M4A stays compatible with existing recordings and the current Android player. */
enum class AudioRecordingQuality(
    val label: String,
    val bitRate: Int,
    val sampleRate: Int,
    val channels: Int,
) {
    SPEECH("Speech · smaller files", 48_000, 24_000, 1),
    HIGH("High quality", 96_000, 44_100, 1);

    /** Payload estimate only: M4A headers and device encoder variation add overhead. */
    fun estimatedBytes(durationMs: Long): Long =
        durationMs.coerceAtLeast(0) / 1000 * bitRate.toLong() / 8

    companion object {
        const val SEGMENT_LENGTH_MS = 30_000L
        const val PREFERENCE_KEY = "audio_recording_quality"
        const val PREFERENCES_NAME = "audio_preferences"

        fun fromStored(value: String?): AudioRecordingQuality =
            entries.firstOrNull { it.name == value } ?: SPEECH
    }
}
