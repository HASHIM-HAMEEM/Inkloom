package com.hashim.notepad.export

import android.content.Context
import com.hashim.notepad.pdf.ImportOwnership
import java.io.File

/** Holds the real import/cleanup leases for every source path through the complete export read. */
class RegistryExportSourceProtector(private val context: Context) : ExportSourceProtector {
    // Pin candidates before reading the DB. Once exact path leases exist, the short capture
    // lease is released; unrelated abandoned assets need not wait for the PDF render.
    override fun protectSnapshotCapture(): AutoCloseable = ImportOwnership.acquire(context, "*")

    override suspend fun <T> withProtectedSources(paths: Set<String>, block: suspend () -> T): T {
        val leases = ArrayList<ImportOwnership.Lease>()
        try {
            paths.forEachIndexed { index, path ->
                leases += ImportOwnership.acquire(context, "pdf-export-$index", listOf(File(path)))
            }
            return block()
        } finally {
            leases.asReversed().forEach { it.close() }
        }
    }
}
