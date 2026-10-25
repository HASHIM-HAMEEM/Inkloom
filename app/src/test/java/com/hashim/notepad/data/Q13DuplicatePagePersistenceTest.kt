package com.hashim.notepad.data

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Q13DuplicatePagePersistenceTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun duplicatePagePreservesEveryPersistedContentFieldAndQueuesDerivedRows() = runBlocking {
        val databaseName = "q13-duplicate-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        val mediaFiles = mutableListOf<File>()
        try {
            assertEquals("Android 15 Robolectric must use SQLite foreign keys", 1, foreignKeys(repo))

            val pdfFile = fixtureFile("q13-source", "%PDF-1.4\n% Q13 identified source\n", mediaFiles)
            val sourceSha = "q13-source-sha-v1"
            val pdfAsset = Asset("q13-pdf-asset", "pdf", pdfFile.absolutePath, pdfFile.length(), sourceSha, 1, "q13-source.pdf")
            val notebookId = repo.createPdfNotebook("Q13 duplicate source", pdfAsset, listOf(612f to 792f), null)
            val sourcePageId = repo.pages(notebookId).first().single().id
            repo.setPageBookmarked(sourcePageId, true)
            repo.setPageRotation(sourcePageId, 90)

            val firstTextId = repo.addTextBlock(
                pageId = sourcePageId,
                xPt = 41.5f,
                yPt = 107.25f,
                wPt = 300.75f,
                content = "Exact Q13 duplicate snippet",
                fontSizePt = 27.5f,
                colorArgb = 0xFF147D92.toInt(),
                rotationDegrees = 13.25f,
            )
            val secondTextId = repo.addTextBlock(
                pageId = sourcePageId,
                xPt = 18f,
                yPt = 262f,
                wPt = 180f,
                content = "Second block keeps nullable color",
                fontSizePt = 19f,
                colorArgb = null,
                rotationDegrees = -7.5f,
            )
            repo.helper.writableDatabase.update("text_blocks", ContentValues().apply { put("direction", "rtl") }, "id = ?", arrayOf(firstTextId))
            repo.helper.writableDatabase.update("text_blocks", ContentValues().apply { put("direction", "ltr") }, "id = ?", arrayOf(secondTextId))

            val firstAsset = mediaAsset("q13-image-a", byteArrayOf(1, 2, 3, 4), mediaFiles)
            val secondAsset = mediaAsset("q13-image-b", byteArrayOf(5, 6, 7, 8), mediaFiles)
            repo.addPageImage(sourcePageId, firstAsset, 12.5f, 22.25f, 144.5f, 88.75f)
            repo.addPageImage(sourcePageId, secondAsset, 233f, 91f, 77.25f, 190.5f)

            val now = 1_700_000_000_000L
            repo.savePdfMark(PdfMark("q13-mark-with-note", notebookId, sourcePageId, PdfMarkKind.HIGHLIGHT, 0x66112233,
                listOf(10f, 20f, 110f, 20f, 10f, 38f, 110f, 38f), 4, 19, "marked exact text", "preserve this note", now, now))
            repo.savePdfMark(PdfMark("q13-mark-without-note", notebookId, sourcePageId, PdfMarkKind.UNDERLINE, 0xAA987654.toInt(),
                listOf(14f, 44f, 204f, 44f, 14f, 49f, 204f, 49f), null, null, "second marked text", null, now + 1, now + 1))

            repo.saveStrokes(sourcePageId, byteArrayOf(10, 20, 30), strokeCount = 2, layer = 0)
            repo.saveStrokes(sourcePageId, byteArrayOf(40, 50, 60, 70), strokeCount = 3, layer = 3)
            repo.replaceOcrWords(sourcePageId, listOf(
                OcrWord(sourcePageId, 0, "Exact", 31.25f, 40.5f, 72.75f, 58.25f, 0.91f),
                OcrWord(sourcePageId, 1, "geometry", 80.5f, 41.75f, 160.25f, 60.5f, 0.87f),
            ), language = "en")
            repo.saveRecognition(sourcePageId, "ink", "en", "handwriting source text")

            // This stale revision is page-owned but must not be reactivated by the duplicate.
            repo.helper.writableDatabase.insertOrThrow("recognition", null, ContentValues().apply {
                put("id", "q13-stale-recognition")
                put("page_id", sourcePageId)
                put("source", "ocr")
                put("language", "en")
                put("text", "stale revision must not copy")
                put("updated_at", now + 2)
                put("source_sha", "q13-source-sha-stale")
                put("pdf_page_index", 0)
            })
            repo.helper.writableDatabase.insertOrThrow("ocr_words", null, ContentValues().apply {
                put("page_id", sourcePageId)
                put("word_index", 99)
                put("text", "stale")
                put("left_pt", 1f); put("top_pt", 2f); put("right_pt", 3f); put("bottom_pt", 4f); put("confidence", 0.1f)
                put("source_sha", "q13-source-sha-stale")
                put("pdf_page_index", 0)
            })

            val sourcePageBefore = repo.pages(notebookId).first().single { it.id == sourcePageId }
            val sourceTextsBefore = repo.textBlocks(sourcePageId).first()
            val sourceImagesBefore = stableImages(repo.pageImages(sourcePageId).first())
            val sourceMarksBefore = repo.pdfMarks(notebookId).first().filter { it.pageId == sourcePageId }
            val sourceOcrBefore = repo.ocrWords(sourcePageId)
            val sourceStrokesBefore = strokeRows(repo, sourcePageId)
            val sourceRecognitionBefore = recognitionRows(repo, sourcePageId)
            assertEquals(listOf("Exact", "geometry"), sourceOcrBefore.map { it.text })
            assertTrue(sourceRecognitionBefore.any { it.source == "ocr" && it.sourceSha == sourceSha && it.pdfPageIndex == 0 })

            repo.helper.writableDatabase.delete("outbox", null, null)
            val duplicatePageId = repo.duplicatePage(sourcePageId)

            val pagesAfter = repo.pages(notebookId).first()
            assertEquals(2, pagesAfter.size)
            assertTrue(pagesAfter.any { it.id == duplicatePageId })
            assertNotEquals(sourcePageId, duplicatePageId)
            val duplicatePage = pagesAfter.single { it.id == duplicatePageId }
            assertEquals(sourcePageBefore.notebookId, duplicatePage.notebookId)
            assertEquals(sourcePageBefore.kind, duplicatePage.kind)
            assertEquals(sourcePageBefore.assetId, duplicatePage.assetId)
            assertEquals(sourcePageBefore.pdfPageIndex, duplicatePage.pdfPageIndex)
            assertEquals(sourcePageBefore.widthPt, duplicatePage.widthPt, 0f)
            assertEquals(sourcePageBefore.heightPt, duplicatePage.heightPt, 0f)
            assertEquals(sourcePageBefore.bookmarked, duplicatePage.bookmarked)
            assertEquals(sourcePageBefore.rotation, duplicatePage.rotation)
            assertEquals(sourcePageBefore, pagesAfter.single { it.id == sourcePageId })

            val duplicateTexts = repo.textBlocks(duplicatePageId).first()
            assertEquals(sourceTextsBefore.size, duplicateTexts.size)
            sourceTextsBefore.sortedWith(compareBy({ it.yPt }, { it.content })).zip(duplicateTexts.sortedWith(compareBy({ it.yPt }, { it.content }))).forEach { (source, duplicate) ->
                assertNotEquals(source.id, duplicate.id)
                assertNotEquals(source.pageId, duplicate.pageId)
                assertEquals(source.xPt, duplicate.xPt, 0f); assertEquals(source.yPt, duplicate.yPt, 0f); assertEquals(source.wPt, duplicate.wPt, 0f)
                assertEquals(source.direction, duplicate.direction); assertEquals(source.content, duplicate.content)
                assertEquals(source.fontSizePt, duplicate.fontSizePt, 0f); assertEquals(source.colorArgb, duplicate.colorArgb); assertEquals(source.rotationDegrees, duplicate.rotationDegrees, 0f)
            }
            assertEquals(sourceTextsBefore, repo.textBlocks(sourcePageId).first())

            val duplicateImages = stableImages(repo.pageImages(duplicatePageId).first())
            assertEquals(sourceImagesBefore.size, duplicateImages.size)
            sourceImagesBefore.zip(duplicateImages).forEach { (source, duplicate) ->
                assertNotEquals(source.id, duplicate.id); assertNotEquals(source.pageId, duplicate.pageId)
                assertEquals(source.assetId, duplicate.assetId); assertEquals(source.xPt, duplicate.xPt, 0f); assertEquals(source.yPt, duplicate.yPt, 0f)
                assertEquals(source.wPt, duplicate.wPt, 0f); assertEquals(source.hPt, duplicate.hPt, 0f); assertEquals(source.localPath, duplicate.localPath)
            }
            assertEquals(sourceImagesBefore, stableImages(repo.pageImages(sourcePageId).first()))

            val duplicateStrokes = strokeRows(repo, duplicatePageId)
            assertEquals(sourceStrokesBefore.map { it.layer }, duplicateStrokes.map { it.layer })
            sourceStrokesBefore.zip(duplicateStrokes).forEach { (source, duplicate) ->
                assertEquals(source.revision, duplicate.revision)
                assertEquals(source.strokeCount, duplicate.strokeCount)
                assertArrayEquals(source.data, duplicate.data)
            }
            assertEquals(sourceStrokesBefore, strokeRows(repo, sourcePageId))

            val duplicateMarks = repo.pdfMarks(notebookId).first().filter { it.pageId == duplicatePageId }
            assertEquals(sourceMarksBefore.size, duplicateMarks.size)
            sourceMarksBefore.sortedBy { it.createdAt }.zip(duplicateMarks.sortedBy { it.createdAt }).forEach { (source, duplicate) ->
                assertNotEquals(source.id, duplicate.id); assertNotEquals(source.pageId, duplicate.pageId)
                assertEquals(source.notebookId, duplicate.notebookId); assertEquals(source.kind, duplicate.kind); assertEquals(source.colorArgb, duplicate.colorArgb)
                assertEquals(source.quads, duplicate.quads); assertEquals(source.charStart, duplicate.charStart); assertEquals(source.charEnd, duplicate.charEnd)
                assertEquals(source.text, duplicate.text); assertEquals(source.note, duplicate.note); assertEquals(source.createdAt, duplicate.createdAt); assertFalse(duplicate.deleted)
            }
            assertEquals(sourceMarksBefore, repo.pdfMarks(notebookId).first().filter { it.pageId == sourcePageId })

            val duplicateOcr = repo.ocrWords(duplicatePageId)
            assertEquals(sourceOcrBefore.map { it.copy(pageId = duplicatePageId) }, duplicateOcr)
            assertTrue(duplicateOcr.none { it.text == "stale" })
            val duplicateRecognition = recognitionRows(repo, duplicatePageId)
            assertTrue(duplicateRecognition.any { it.source == "ocr" && it.text == "Exact geometry" && it.sourceSha == sourceSha && it.pdfPageIndex == 0 })
            assertTrue(duplicateRecognition.none { it.text.contains("stale") })
            assertTrue(duplicateRecognition.any { it.source == "ink" && it.text == "handwriting source text" })
            val expectedCopiedRecognition = sourceRecognitionBefore
                .filter { it.source != "text" && (it.source != "ocr" || (it.sourceSha == sourceSha && it.pdfPageIndex == 0)) }
                .sortedWith(compareBy({ it.source }, { it.sourceSha }, { it.pdfPageIndex }, { it.text }))
            assertEquals(expectedCopiedRecognition, duplicateRecognition.filter { it.source != "text" }.sortedWith(compareBy({ it.source }, { it.sourceSha }, { it.pdfPageIndex }, { it.text })))
            assertEquals(sourceRecognitionBefore, recognitionRows(repo, sourcePageId))

            val duplicateSearchHits = repo.search("Q13 duplicate snippet")
            assertTrue(duplicateSearchHits.any { it.pageId == duplicatePageId && it.source == "text" && it.snippet.contains("Exact Q13 duplicate snippet") })
            val duplicateOcrHits = repo.search("Exact geometry").filter { it.source == "ocr" }
            assertEquals(setOf(sourcePageId, duplicatePageId), duplicateOcrHits.map { it.pageId }.toSet())

            sourceTextsBefore.forEach { assertEquals(0, pending(repo, "text_blocks", it.id)) }
            duplicateTexts.forEach { assertEquals(1, pending(repo, "text_blocks", it.id)) }
            duplicateImages.forEach { assertEquals(1, pending(repo, "page_images", it.id)) }
            duplicateMarks.forEach { assertEquals(1, pending(repo, "pdf_marks", it.id)) }
            assertEquals(1, pending(repo, "pages", duplicatePageId)); assertEquals(1, pending(repo, "stroke_batches", duplicatePageId))
            assertEquals(1, pending(repo, "recognition", duplicatePageId)); assertEquals(1, pending(repo, "notebooks", notebookId))
            assertTrue(foreignKeyViolations(repo).isEmpty())
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
            mediaFiles.forEach { it.delete() }
        }
    }

    private fun fixtureFile(name: String, content: String, files: MutableList<File>): File = File(context.cacheDir, "$name-${UUID.randomUUID()}.pdf").apply {
        writeBytes(content.toByteArray()); files += this
    }

    private fun mediaAsset(name: String, bytes: ByteArray, files: MutableList<File>): Asset {
        val file = File(context.cacheDir, "$name-${UUID.randomUUID()}.bin").apply { writeBytes(bytes) }
        files += file
        return Asset(UUID.randomUUID().toString(), "image", file.absolutePath, bytes.size.toLong(), "fixture-$name", null, name)
    }

    private fun stableImages(images: List<PageImage>) = images.sortedWith(compareBy<PageImage>({ it.assetId }, { it.xPt }, { it.yPt }, { it.wPt }, { it.hPt }))

    private data class StrokeRow(val layer: Int, val revision: Int, val strokeCount: Int, val data: ByteArray) {
        override fun equals(other: Any?): Boolean = other is StrokeRow && layer == other.layer && revision == other.revision && strokeCount == other.strokeCount && data.contentEquals(other.data)
        override fun hashCode(): Int = (((layer * 31 + revision) * 31 + strokeCount) * 31) + data.contentHashCode()
    }

    private data class RecognitionRow(val source: String, val language: String?, val text: String, val sourceSha: String?, val pdfPageIndex: Int?)

    private fun strokeRows(repo: NotePadRepository, pageId: String): List<StrokeRow> = repo.helper.readableDatabase.rawQuery(
        "select layer, revision, stroke_count, data from stroke_batches where page_id = ? order by layer", arrayOf(pageId)
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(StrokeRow(cursor.getInt(0), cursor.getInt(1), cursor.getInt(2), cursor.getBlob(3))) } }

    private fun recognitionRows(repo: NotePadRepository, pageId: String): List<RecognitionRow> = repo.helper.readableDatabase.rawQuery(
        "select source, language, text, source_sha, pdf_page_index from recognition where page_id = ? order by source, source_sha, pdf_page_index, text", arrayOf(pageId)
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(RecognitionRow(cursor.getString(0), if (cursor.isNull(1)) null else cursor.getString(1), cursor.getString(2), if (cursor.isNull(3)) null else cursor.getString(3), if (cursor.isNull(4)) null else cursor.getInt(4))) } }

    private fun pending(repo: NotePadRepository, table: String, rowId: String): Int = repo.helper.readableDatabase.rawQuery(
        "select count(*) from outbox where table_name = ? and row_id = ?", arrayOf(table, rowId)
    ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) }

    private fun foreignKeys(repo: NotePadRepository): Int = repo.helper.readableDatabase.rawQuery("pragma foreign_keys", null).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) }

    private fun foreignKeyViolations(repo: NotePadRepository): List<String> = repo.helper.readableDatabase.rawQuery("pragma foreign_key_check", null).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
}
