package com.hashim.notepad.pdf

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Integrity is the model revision. Active weights are never removed before a verified replacement is ready. */
internal object OcrModelFiles {
    fun verify(file: File, spec: OcrModelSpec): Boolean =
        file.isFile && file.length() == spec.sizeBytes && runCatching { sha256(file) == spec.sha256 }.getOrDefault(false)

    fun sha256(file: File): String = file.inputStream().buffered().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** False means the already-active file matched the pinned revision; no source was opened. */
    @Synchronized
    fun install(
        destination: File,
        spec: OcrModelSpec,
        checkCancellation: () -> Unit = {},
        openSource: () -> InputStream,
    ): Boolean {
        checkCancellation()
        if (verify(destination, spec)) return false
        val parent = destination.parentFile ?: throw IOException("OCR model has no parent directory")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create OCR model directory")
        val partial = File(parent, ".${destination.name}.${UUID.randomUUID()}.part")
        try {
            openSource().use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var size = 0L
                    while (true) {
                        checkCancellation()
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > spec.sizeBytes) throw IOException("OCR model exceeds pinned size")
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            checkCancellation()
            commitVerified(partial, destination, spec)
            return true
        } finally {
            partial.delete()
        }
    }

    fun commitVerified(partial: File, destination: File, spec: OcrModelSpec) {
        if (!verify(partial, spec)) throw IOException("OCR model size or SHA-256 mismatch: ${spec.code}")
        // Both paths are in the same app-private directory. If atomic replacement is unsupported, fail safely.
        Files.move(partial.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
