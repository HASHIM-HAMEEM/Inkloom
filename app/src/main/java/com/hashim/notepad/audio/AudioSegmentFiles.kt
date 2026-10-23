package com.hashim.notepad.audio

import java.io.File

object AudioSegmentFiles {
    /** Local recordings store a basename; synced recordings store an absolute assets path. */
    fun resolve(filesDir: File, recordingId: String, storedPath: String): File? {
        if (recordingId.isBlank() || storedPath.isBlank()) return null
        return runCatching {
            val audioRoot = File(filesDir, "audio").canonicalFile
            val recordingDir = File(audioRoot, recordingId).canonicalFile
            if (!recordingDir.path.startsWith(audioRoot.path + File.separator)) return null
            val assetsDir = File(filesDir, "assets").canonicalFile
            val stored = File(storedPath)
            val file = (if (stored.isAbsolute) stored else File(recordingDir, storedPath)).canonicalFile
            if (file.path.startsWith(recordingDir.path + File.separator) ||
                (stored.isAbsolute && file.path.startsWith(assetsDir.path + File.separator))
            ) file else null
        }.getOrNull()
    }
}
