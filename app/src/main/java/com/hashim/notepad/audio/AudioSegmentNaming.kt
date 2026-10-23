package com.hashim.notepad.audio

import java.io.File

/** Reconcile with the files, not a second recorder engine's stale segment counter. */
internal fun nextAudioSegmentIndex(directory: File, minimum: Int = 0): Int {
    val last = directory.listFiles().orEmpty().mapNotNull {
        Regex("segment-(\\d+)\\.m4a(?:\\.tmp)?").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull()
    }.maxOrNull() ?: -1
    return maxOf(minimum, last + 1)
}
