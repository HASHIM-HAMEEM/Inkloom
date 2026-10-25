package com.hashim.notepad.export

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.ink.InkTextures
import com.hashim.notepad.ink.PageTemplateRenderer
import com.hashim.notepad.ink.StrokeStore
import com.hashim.notepad.ink.TextBlockPainter
import com.hashim.notepad.ink.drawStrokes
import com.hashim.notepad.pdf.PdfPageSource
import com.hashim.notepad.pdf.PdfiumDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

/** Flattens a notebook (PDF/template pages + ink) into a single PDF rendered with the same Ink renderer used on screen. */
class PdfExporter(
    private val context: Context,
    private val repo: NotePadRepository,
    private val sourceProtector: ExportSourceProtector = NoOpExportSourceProtector,
    private val primaryExporter: PdfExportBackend = PdfExportBackend { notebookId, title, options, onProgress ->
        PdfBoxExporter(context, repo, sourceProtector).exportNotebook(notebookId, title, options, onProgress)
    },
) {

    suspend fun exportNotebook(
        notebookId: String,
        title: String,
        options: PdfExportOptions = PdfExportOptions(),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): File = try {
        primaryExporter.exportNotebook(notebookId, title, options, onProgress)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        withContext(Dispatchers.IO) {
            val capture = sourceProtector.protectSnapshotCapture()
            try {
                val snapshot = repo.pdfExportSnapshot(notebookId, options.pageRange)
                sourceProtector.withProtectedSources(snapshot.sourceFilePaths()) {
                    capture.close()
                    legacyExportNotebook(snapshot, title, options, onProgress, failure)
                }
            } finally {
                capture.close()
            }
        }
    }

    private suspend fun legacyExportNotebook(
        snapshot: com.hashim.notepad.data.PdfExportSnapshot,
        title: String,
        options: PdfExportOptions,
        onProgress: (Int, Int) -> Unit,
        primaryFailure: Throwable,
    ): File = withContext(Dispatchers.Default) {
        val pagePlan = try {
            planPdfExportPages(snapshot.pages.map { it.page }, options.pageRange)
        } catch (rangeFailure: Throwable) {
            throw IllegalArgumentException("PDF export page range is invalid", rangeFailure)
        }
        // The fallback is intentionally snapshot-only. Re-reading repository state here could
        // combine a new edit with the captured primary-failure state and publish incoherent PDF.
        if (snapshot.marks.any { !it.deleted }) throw primaryFailure
        if (options.includeText) {
            for (planned in pagePlan) {
                if (snapshot.pages.first { it.page.id == planned.page.id }.ocrWords.isNotEmpty()) {
                    throw IllegalStateException(
                        "PDF fallback cannot preserve OCR text on selected page ${planned.page.id}; export was not published",
                    )
                }
            }
        }
        if (!options.includeMarks && pagePlan.any { it.page.kind == PageKind.PDF }) {
            throw IllegalStateException(
                "PDF fallback cannot remove imported PDF annotations from the selected range; export was not published",
            )
        }
        val paperArgb = snapshot.paperColor
            ?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: Color.WHITE
        val outputFiles = allocatePdfOutputFiles(File(context.cacheDir, "exports"), title)
        val doc = PdfDocument()
        val renderer = CanvasStrokeRenderer.create(InkTextures.textureStore)
        val sources = HashMap<String, PdfPageSource>()
        val pagesById = snapshot.pages.associateBy { it.page.id }
        try {
            pagePlan.forEachIndexed { i, planned ->
                val page = planned.page
                val pageSnapshot = pagesById[page.id] ?: error("Missing fallback page snapshot")
                val info = PdfDocument.PageInfo.Builder(page.widthPt.toInt(), page.heightPt.toInt(), i + 1).create()
                val pdfPage = doc.startPage(info)
                val canvas = pdfPage.canvas
                canvas.drawColor(paperArgb)
                drawBackground(canvas, page, pageSnapshot.sourceAsset, sources, paperArgb)
                if (options.includeImages) {
                    pageSnapshot.images.forEach { image ->
                        val bitmap = BitmapFactory.decodeFile(image.localPath)
                            ?: error("Fallback could not decode selected image ${image.id}")
                        try {
                            canvas.drawBitmap(bitmap, null, RectF(image.xPt, image.yPt, image.xPt + image.wPt, image.yPt + image.hPt), Paint(Paint.FILTER_BITMAP_FLAG))
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
                if (options.includeInk) {
                    pageSnapshot.strokeData?.let { bytes ->
                        val strokes = runCatching { StrokeStore.decode(bytes) }
                            .getOrElse { error("Fallback could not decode selected ink for page ${page.id}") }
                        drawStrokes(canvas, strokes, renderer, Matrix(), paperArgb)
                    }
                }
                if (options.includeText) {
                    for (b in pageSnapshot.textBlocks) TextBlockPainter.draw(canvas, b, false, paperArgb)
                }
                doc.finishPage(pdfPage)
                onProgress(i + 1, pagePlan.size)
            }
            outputFiles.temporary.outputStream().use { doc.writeTo(it) }
            check(outputFiles.temporary.renameTo(outputFiles.result)) { "Could not commit fallback export" }
            outputFiles.result
        } finally {
            doc.close()
            outputFiles.temporary.delete()
            if (!outputFiles.result.exists()) outputFiles.result.delete()
            withContext(NonCancellable + PdfiumDispatcher.dispatcher) {
                sources.values.forEach { it.close() }
            }
        }
    }

    private suspend fun drawBackground(
        canvas: Canvas,
        page: Page,
        sourceAsset: com.hashim.notepad.data.Asset?,
        sources: HashMap<String, PdfPageSource>,
        paperArgb: Int,
    ) {
        when (page.kind) {
            PageKind.PDF -> {
                val asset = sourceAsset ?: error("Fallback cannot render page ${page.id}: missing PDF asset")
                val src = sources[asset.id] ?: withContext(PdfiumDispatcher.dispatcher) {
                    PdfPageSource(context, File(asset.localPath), com.hashim.notepad.pdf.PdfPasswordVault(context).read(asset.id))
                        .also { sources[asset.id] = it }
                }
                val bmp = withContext(PdfiumDispatcher.dispatcher) {
                    src.render(page.pdfPageIndex ?: 0, (page.widthPt * 2).toInt())
                }
                val m = Matrix().apply { setScale(page.widthPt / bmp.width, page.heightPt / bmp.height) }
                canvas.drawBitmap(bmp, m, Paint(Paint.FILTER_BITMAP_FLAG))
                bmp.recycle()
            }
            else -> {
                val darkPaper = Color.luminance(paperArgb)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (darkPaper < 0.5f) 0xFF3A3A40.toInt() else 0xFFC9CDD6.toInt()
                    strokeWidth = 0.5f
                }
                PageTemplateRenderer.draw(canvas, paint, page.widthPt, page.heightPt, page.kind)
            }
        }
    }

    fun share(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Export PDF").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
