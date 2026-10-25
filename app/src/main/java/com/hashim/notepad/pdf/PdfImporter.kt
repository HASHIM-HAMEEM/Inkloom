package com.hashim.notepad.pdf

import android.content.Context
import android.net.Uri
import com.hashim.notepad.data.Asset
import com.hashim.notepad.data.NotePadRepository
import io.legere.pdfiumandroid.api.PdfPasswordException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

class PdfPasswordRequiredException : IllegalArgumentException("This PDF requires a password")
class PdfPasswordIncorrectException : IllegalArgumentException("Incorrect PDF password")
class InvalidPdfException(message: String) : IllegalArgumentException(message)

data class PdfAppendResult(
    val asset: Asset,
    val pageCount: Int,
    val committed: Boolean,
    val ocrQueued: Boolean,
)

/** Copies and validates a PDF before atomically creating its notebook, asset and page rows. */
class PdfImporter(
    private val context: Context,
    private val repo: NotePadRepository,
    private val inputFactory: ((Uri) -> InputStream?)? = null,
    private val pageSizeReader: (suspend (File, String?) -> List<Pair<Float, Float>>)? = null,
    private val queueAutomaticOcr: (String) -> Unit = { notebookId ->
        PdfOcrWorker.enqueueAutomatic(context, notebookId)
    },
) {
    suspend fun importAsNotebook(
        uri: Uri,
        folderId: String? = null,
        title: String? = null,
        password: String? = null,
        onCommitted: suspend (String) -> Unit = {},
        onProgress: (ImportProgress) -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        val staged = storage().copy(uri, "pdf", "Imported PDF", onProgress)
        var committed = false
        var committedNotebookId: String? = null
        try {
            validatePdf(staged.temporaryFile)
            val sizes = readPdfPageSizes(staged.temporaryFile, password)
            if (sizes.isEmpty()) throw InvalidPdfException("This PDF has no readable pages")
            currentCoroutineContext().ensureActive()
            val asset = staged.promote().copy(pageCount = sizes.size)
            val notebookId = withContext(NonCancellable) {
                val id = repo.createPdfNotebook(
                    title?.trim()?.takeIf(String::isNotEmpty) ?: staged.name.removeSuffix(".pdf").removeSuffix(".PDF"),
                    asset, sizes, folderId,
                )
                // The file is protected until the asset/page rows are durable.
                committed = true
                committedNotebookId = id
                persistPassword(asset.id, password)
                staged.release()
                // UI queues must stop offering this already-committed file, even if
                // cancellation or optional text indexing happens after this point.
                onCommitted(id)
                id
            }
            onProgress(ImportProgress(staged.name, 70))
            indexTextLayer(notebookId, File(asset.localPath), staged.name, onProgress)
            // Scanned pages become searchable without the user having to find "Recognize" in the reader menu.
            runCatching { queueAutomaticOcr(notebookId) }
                .onFailure { android.util.Log.w("PdfImporter", "Could not queue background OCR for $notebookId", it) }
            onProgress(ImportProgress(staged.name, 100))
            notebookId
        } catch (error: Throwable) {
            if (!committed) {
                staged.discard()
            } else if (error !is CancellationException && committedNotebookId != null) {
                android.util.Log.w("PdfImporter", "PDF was saved; optional follow-up failed (${error.javaClass.simpleName})")
                return@withContext committedNotebookId!!
            }
            throw error
        }
    }

    /**
     * Stages, validates, and appends a PDF to an existing notebook. Copying, hashing, validation,
     * and native page parsing stay off the caller dispatcher. Promotion and addPdfPages share one
     * non-cancellable boundary so cancellation cannot leave a committed row without its file lease.
     */
    suspend fun appendToNotebook(
        notebookId: String,
        uri: Uri,
        password: String? = null,
        onProgress: (ImportProgress) -> Unit = {},
    ): PdfAppendResult = withContext(Dispatchers.IO) {
        val staged = storage().copy(uri, "pdf", "Appended PDF", onProgress)
        var committed = false
        try {
            validatePdf(staged.temporaryFile)
            onProgress(ImportProgress(staged.name, 60))
            val sizes = readPdfPageSizes(staged.temporaryFile, password)
            if (sizes.isEmpty()) throw InvalidPdfException("This PDF has no readable pages")
            currentCoroutineContext().ensureActive()
            onProgress(ImportProgress(staged.name, 75))
            val asset = withContext(NonCancellable) {
                val promoted = staged.promote().copy(pageCount = sizes.size)
                repo.addPdfPages(notebookId, promoted, sizes)
                // addPdfPages commits the asset and every page in one SQLite transaction.
                committed = true
                persistPassword(promoted.id, password)
                staged.release()
                promoted
            }
            onProgress(ImportProgress(staged.name, 90))
            // OCR is deliberately post-commit. A queueing failure must not report the append as failed
            // or delete the newly committed asset; the reader/bulk-index path remains available later.
            val ocrQueued = runCatching { queueAutomaticOcr(notebookId) }.isSuccess
            onProgress(ImportProgress(staged.name, 100))
            PdfAppendResult(asset, sizes.size, committed = true, ocrQueued = ocrQueued)
        } catch (error: Throwable) {
            if (!committed) staged.discard()
            throw error
        }
    }

    private fun storage(): ImportStorage = ImportStorage(
        context,
        inputFactory ?: { uri -> context.contentResolver.openInputStream(uri) },
    )

    /** Password storage must never turn a committed file/row pair into a reported failed import. */
    private fun persistPassword(assetId: String, password: String?) {
        if (password.isNullOrEmpty()) return
        runCatching { PdfPasswordVault(context).save(assetId, password) }
            .onFailure { android.util.Log.w("PdfImporter", "Could not persist PDF password for $assetId", it) }
    }

    private suspend fun readPdfPageSizes(file: File, password: String?): List<Pair<Float, Float>> = try {
        pageSizeReader?.invoke(file, password) ?: withContext(PdfiumDispatcher.dispatcher) {
            PdfPageSource(context, file, password).use { it.pageSizesPt() }
        }
    } catch (error: Throwable) {
        when (error) {
            is CancellationException -> throw error
            is PdfPasswordRequiredException, is PdfPasswordIncorrectException -> throw error
            is PdfPasswordException -> if (password.isNullOrEmpty()) {
                throw PdfPasswordRequiredException()
            } else {
                throw PdfPasswordIncorrectException()
            }
            is InvalidPdfException -> throw error
            else -> throw InvalidPdfException("This PDF is damaged or unsupported")
        }
    }

    private fun validatePdf(file: File) {
        if (file.length() < 16) throw InvalidPdfException("This file is too small to be a valid PDF")
        val head = ByteArray(5)
        file.inputStream().use {
            if (it.read(head) != head.size || String(head, Charsets.US_ASCII) != "%PDF-") {
                throw InvalidPdfException("This file is not a PDF")
            }
        }
        val tail = readTail(file, 64 * 1024)
        if (!String(tail, Charsets.ISO_8859_1).contains("%%EOF")) throw InvalidPdfException("This PDF appears incomplete or damaged")
    }

    private fun readTail(file: File, maximum: Int): ByteArray {
        val bytes = ByteArray(minOf(file.length(), maximum.toLong()).toInt())
        file.inputStream().use { input ->
            input.skip((file.length() - bytes.size).coerceAtLeast(0))
            var at = 0
            while (at < bytes.size) {
                val count = input.read(bytes, at, bytes.size - at)
                if (count < 0) break
                at += count
            }
        }
        return bytes
    }

    private suspend fun indexTextLayer(notebookId: String, file: File, filename: String, progress: (ImportProgress) -> Unit) {
        val pages = repo.pages(notebookId).first()
        val annotations = runCatching { PdfAnnotations.scan(file) }.getOrDefault(emptyMap())
        withContext(PdfiumDispatcher.dispatcher) {
            PdfPageSource(context, file, PdfPasswordVault(context).read(file.name.substringBefore('.'))).use { source ->
                for ((index, page) in pages.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val sourceIndex = page.pdfPageIndex ?: continue
                    val text = runCatching { source.text(sourceIndex) }.getOrDefault("").trim()
                    if (text.isNotEmpty()) repo.saveRecognition(page.id, "pdf", null, text)
                    val notes = annotations[sourceIndex]?.joinToString("\n").orEmpty()
                    if (notes.isNotEmpty()) repo.saveRecognition(page.id, "pdf_annot", null, notes)
                    progress(ImportProgress(filename, 70 + (index + 1) * 29 / pages.size.coerceAtLeast(1)))
                }
            }
        }
    }
}
