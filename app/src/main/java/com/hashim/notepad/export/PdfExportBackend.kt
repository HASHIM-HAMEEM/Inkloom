package com.hashim.notepad.export

import java.io.File
import java.util.UUID

/** Production export backend seam; the default implementation remains PdfBoxExporter. */
fun interface PdfExportBackend {
    suspend fun exportNotebook(
        notebookId: String,
        title: String,
        options: PdfExportOptions,
        onProgress: (Int, Int) -> Unit,
    ): File
}

internal data class PdfOutputFiles(
    val result: File,
    val temporary: File,
)

/** Reserves a unique result/temp pair so same-title exports never share a path. */
internal fun allocatePdfOutputFiles(directory: File, title: String): PdfOutputFiles {
    directory.mkdirs()
    val safe = title.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").ifBlank { "notebook" }
        .take(80)
    val token = UUID.randomUUID().toString()
    val result = File(directory, "$safe-$token.pdf")
    val temporary = File(directory, ".$safe-$token.pdf.part")
    check(temporary.createNewFile()) { "Could not reserve temporary export output" }
    return PdfOutputFiles(result, temporary)
}
