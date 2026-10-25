package com.hashim.notepad.validation

import android.graphics.Bitmap
import android.net.Uri
import androidx.ink.brush.Brush
import androidx.ink.brush.ExperimentalInkCustomBrushApi
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.audio.AudioSegmentFiles
import com.hashim.notepad.audio.AudioTimeline
import com.hashim.notepad.data.Asset
import com.hashim.notepad.data.InkHistoryStore
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.data.PdfMark
import com.hashim.notepad.data.PdfMarkKind
import com.hashim.notepad.export.PdfExporter
import com.hashim.notepad.ink.StrokeStore
import com.hashim.notepad.pdf.PdfImporter
import com.hashim.notepad.pdf.PdfPageSource
import com.hashim.notepad.ui.restoreValidatedInkHistory
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * These tests deliberately use target-context files and the production import/export paths.
 * They are native-device checks; host PDF mocks and host-only fake canvases are not substitutes.
 */
@OptIn(ExperimentalInkCustomBrushApi::class)
@RunWith(AndroidJUnit4::class)
class NativeRoundTripInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun validPdfImportRenderAnnotationDuplicateDeleteAndExportRoundTrip() = runBlocking {
        val source = copyAsset("n03-stored-import.pdf", "native-roundtrip-source.pdf")
        val databaseName = "native-pdf-roundtrip-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        var notebookId: String? = null
        var importedAssetPath: String? = null
        try {
            notebookId = PdfImporter(context, repo).importAsNotebook(
                uri = Uri.fromFile(source),
                title = "Instrumentation sample PDF",
            )
            val importedPages = repo.pages(notebookId).first()
            assertTrue("native import must create at least one page", importedPages.isNotEmpty())
            val importedPage = importedPages.first()
            importedAssetPath = importedPage.assetId?.let { repo.asset(it)?.localPath }
            assertEquals(PageKind.PDF, importedPage.kind)

            PdfPageSource(context, source).use { nativePdfium ->
                assertTrue(nativePdfium.pageSizesPt().isNotEmpty())
                val bitmap = nativePdfium.render(importedPage.pdfPageIndex ?: 0, 640)
                try {
                    assertTrue("PDFium returned an empty bitmap", bitmap.width > 0 && bitmap.height > 0)
                    assertHasVisiblePixels(bitmap)
                } finally {
                    bitmap.recycle()
                }
            }

            val now = System.currentTimeMillis()
            val markId = UUID.randomUUID().toString()
            repo.savePdfMark(
                PdfMark(
                    id = markId,
                    notebookId = notebookId,
                    pageId = importedPage.id,
                    kind = PdfMarkKind.HIGHLIGHT,
                    colorArgb = 0x80FFCC33.toInt(),
                    quads = listOf(24f, importedPage.heightPt - 48f, 220f, importedPage.heightPt - 48f, 24f, importedPage.heightPt - 66f, 220f, importedPage.heightPt - 66f),
                    charStart = null,
                    charEnd = null,
                    text = "instrumentation mark",
                    note = null,
                    createdAt = now,
                    updatedAt = now,
                    deleted = false,
                ),
            )
            assertTrue(repo.pdfMarks(notebookId).first().any { it.id == markId && !it.deleted })

            val duplicateId = repo.duplicatePage(importedPage.id)
            val afterDuplicate = repo.pages(notebookId).first()
            assertEquals("duplicate must preserve the imported page", 2, afterDuplicate.size)
            assertTrue(afterDuplicate.any { it.id == duplicateId })
            assertTrue(repo.pdfMarks(notebookId).first().count { !it.deleted } >= 2)

            val exported = PdfExporter(context, repo).exportNotebook(notebookId, "native-roundtrip-export")
            assertTrue("export must create a non-empty real file", exported.isFile && exported.length() > 0)
            PdfPageSource(context, exported).use { exportedPdfium ->
                assertEquals(2, exportedPdfium.pageSizesPt().size)
                val bitmap = exportedPdfium.render(0, 640)
                try {
                    assertTrue(bitmap.width > 0 && bitmap.height > 0)
                    assertHasVisiblePixels(bitmap)
                } finally {
                    bitmap.recycle()
                }
            }

            repo.deletePage(duplicateId)
            assertEquals(1, repo.pages(notebookId).first().size)
            repo.deletePdfMark(markId)
            assertTrue(repo.pdfMarks(notebookId).first().none { it.id == markId && !it.deleted })
            repo.deleteNotebook(notebookId)
            assertTrue(repo.notebooks().first().none { it.id == notebookId })
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            importedAssetPath?.let { File(it).delete() }
            source.delete()
        }
    }

    @Test
    fun nativeInkBatchPreservesPressureAndRepositoryRoundTripsIt() = runBlocking {
        val databaseName = "native-ink-roundtrip-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Synthetic pressure sample", null)
            val pageId = repo.addPage(notebookId, PageKind.BLANK)
            val brush = Brush.createWithColorIntArgb(StockBrushes.pressurePen(), 0xFF333333.toInt(), 2f, 0.1f)
            val batch = MutableStrokeInputBatch()
            batch.add(StrokeInput.create(20f, 20f, 0L, InputToolType.STYLUS, 0.04f, 0.2f, 0f, 0f))
            batch.add(StrokeInput.create(40f, 40f, 16L, InputToolType.STYLUS, 0.04f, 0.8f, 0f, 0f))
            val stroke = Stroke(brush, batch.toImmutable())
            val encoded = StrokeStore.encode(listOf(stroke))
            repo.saveStrokes(pageId, encoded, strokeCount = 1)
            val persisted = repo.loadStrokes(pageId)
            assertNotNull(persisted)
            val decoded = StrokeStore.decode(persisted!!)
            assertEquals(1, decoded.size)
            assertEquals(2, decoded.single().inputs.size)
            assertEquals(0.2f, decoded.single().inputs[0].pressure, 0.001f)
            assertEquals(0.8f, decoded.single().inputs[1].pressure, 0.001f)
            assertEquals(40f, decoded.single().inputs[1].x, 0.001f)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun nativeInkHistoryRestoreValidatesRealBatchAndPreservesCurrentCheckpoint() = runBlocking {
        val databaseName = "native-ink-history-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        try {
            val notebookId = repo.createNotebook("Native history sample", null)
            val pageId = repo.addPage(notebookId, PageKind.BLANK)
            fun stroke(x: Float, y: Float): Stroke {
                val batch = MutableStrokeInputBatch()
                batch.add(StrokeInput.create(x, y, 0L, InputToolType.STYLUS, 0.04f, 0.45f, 0f, 0f))
                batch.add(StrokeInput.create(x + 20f, y + 20f, 16L, InputToolType.STYLUS, 0.04f, 0.75f, 0f, 0f))
                return Stroke(
                    Brush.createWithColorIntArgb(StockBrushes.pressurePen(), 0xFF333333.toInt(), 2f, 0.1f),
                    batch.toImmutable(),
                )
            }
            val first = StrokeStore.encode(listOf(stroke(20f, 20f)))
            val second = StrokeStore.encode(listOf(stroke(80f, 80f)))
            repo.saveStrokes(pageId, first, strokeCount = 1)
            repo.saveStrokes(pageId, second, strokeCount = 1)

            val prior = InkHistoryStore(repo).revisions(pageId).first { it.data.contentEquals(first) }
            restoreValidatedInkHistory(InkHistoryStore(repo), pageId, prior.id)

            assertTrue(repo.loadStrokes(pageId)!!.contentEquals(first))
            val history = InkHistoryStore(repo).revisions(pageId, 20)
            assertTrue(history.any { it.source == "restore-current" && it.data.contentEquals(second) })
            assertTrue(history.any { it.source == "restore-result" && it.data.contentEquals(first) })
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun audioSegmentsPersistAndMapToPlaybackPositionsWithoutRecordingNoteContents() = runBlocking {
        val databaseName = "native-audio-segments-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        var recordingId: String? = null
        try {
            val notebookId = repo.createNotebook("Isolated audio sample", null)
            recordingId = UUID.randomUUID().toString()
            repo.createAudioRecording(recordingId, notebookId, "Synthetic segment sample", startedAt = 100L)
            val segmentDir = File(context.filesDir, "audio/$recordingId").apply { mkdirs() }
            val first = File(segmentDir, "segment-0001.m4a").apply { writeBytes(byteArrayOf(0x00, 0x01, 0x02)) }
            val second = File(segmentDir, "segment-0002.m4a").apply { writeBytes(byteArrayOf(0x03, 0x04, 0x05)) }
            repo.appendAudioSegment(recordingId, first.name, 1_200L)
            repo.appendAudioSegment(recordingId, second.name, 800L)
            repo.finishAudioRecording(recordingId)
            val recording = repo.audioRecordings(notebookId).first().single()
            assertEquals(listOf(first.name, second.name), recording.segments)
            assertEquals(2_000L, recording.durationMs)
            assertTrue(AudioSegmentFiles.resolve(context.filesDir, recordingId, recording.segments[0])?.isFile == true)
            assertEquals(1, AudioTimeline.segmentAt(listOf(1_200L, 800L), 1_300L)?.segmentIndex)
            assertEquals(100L, AudioTimeline.segmentAt(listOf(1_200L, 800L), 1_300L)?.offsetMs)
            assertEquals(900L, AudioTimeline.audioPositionAt(1_200L, listOf(com.hashim.notepad.audio.AudioPause(400L, 700L))))
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            recordingId?.let { File(context.filesDir, "audio/$it").deleteRecursively() }
        }
    }

    private fun copyAsset(name: String, outputName: String): File {
        val file = File(context.cacheDir, outputName)
        instrumentation.context.assets.open(name).use { input -> file.outputStream().use(input::copyTo) }
        return file
    }

    private fun assertHasVisiblePixels(bitmap: Bitmap) {
        var nonWhite = 0
        val stepX = (bitmap.width / 32).coerceAtLeast(1)
        val stepY = (bitmap.height / 32).coerceAtLeast(1)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                if ((pixel and 0x00FFFFFF) != 0x00FFFFFF) nonWhite++
                x += stepX
            }
            y += stepY
        }
        assertTrue("rendered page was entirely blank/white", nonWhite > 0)
    }
}
