package com.hashim.notepad.data

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * Production repository/SQLite regression for Q14. Native PDF rendering and OCR execution are
 * covered by the instrumented fixture; this host fixture focuses on atomic extraction and every
 * persisted page-scoped child/derived row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ14ExtractPageRangeHostTest {
    private lateinit var context: Context
    private lateinit var repository: NotePadRepository
    private lateinit var databaseName: String
    private val fixtureFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        databaseName = "review-q14-${UUID.randomUUID()}.db"
        repository = NotePadRepository(context, databaseName)
    }

    @After
    fun tearDown() {
        repository.helper.close()
        context.deleteDatabase(databaseName)
        fixtureFiles.forEach { it.delete() }
    }

    @Test
    fun extractionRebuildsTypedSearchAndCopiesScopedRecognitionGeometryAndMarks() = runBlocking {
        val sourceSha = "q14-source-sha-v1"
        val asset = pdfAsset("q14-source", sourceSha, pageCount = 2)
        val notebookId = repository.createPdfNotebook("Q14 source", asset, listOf(612f to 792f, 612f to 792f), null)
        val sourcePages = repository.pages(notebookId).first()
        val typedPageId = sourcePages[0].id
        val ocrPageId = sourcePages[1].id
        val typedBlockId = repository.addTextBlock(typedPageId, 31f, 42f, 210f, "نص typed-Q14 مميز", 19f, 0xFF123456.toInt(), 7f)
        repository.saveRecognition(ocrPageId, "ink", "en", "handwriting-Q14-source")
        val sourceOcrWords = listOf(
            OcrWord(ocrPageId, 0, "ocr-Q14-source", 11f, 22f, 88f, 44f, 0.97f),
            OcrWord(ocrPageId, 1, "العربية", 92f, 22f, 176f, 44f, 0.91f),
        )
        repository.replaceOcrWords(ocrPageId, sourceOcrWords, "ara+eng")
        val mark = PdfMark("q14-mark-${UUID.randomUUID()}", notebookId, ocrPageId, PdfMarkKind.HIGHLIGHT, 0x66FF00FF,
            listOf(10f, 20f, 110f, 20f, 10f, 34f, 110f, 34f), 2, 12, "ocr-Q14-source", "Q14 mark note", 1_700_000_000_000L, 1_700_000_000_000L)
        repository.savePdfMark(mark)

        // A stale OCR revision is deliberately present on the source page; extraction must not revive it.
        repository.helper.writableDatabase.insertOrThrow("recognition", null, ContentValues().apply {
            put("id", "q14-stale-recognition"); put("page_id", ocrPageId); put("source", "ocr"); put("language", "en")
            put("text", "stale-q14-revision"); put("updated_at", 1_700_000_000_002L); put("source_sha", "q14-source-sha-old"); put("pdf_page_index", 1)
        })
        repository.helper.writableDatabase.insertOrThrow("ocr_words", null, ContentValues().apply {
            put("page_id", ocrPageId); put("word_index", 98); put("text", "stale-q14-word")
            put("left_pt", 1f); put("top_pt", 2f); put("right_pt", 3f); put("bottom_pt", 4f); put("confidence", 0.1f)
            put("source_sha", "q14-source-sha-old"); put("pdf_page_index", 1)
        })

        val sourcePagesBefore = repository.pages(notebookId).first()
        val sourceTyped = repository.textBlocks(typedPageId).first().single { it.id == typedBlockId }
        val sourceOcrBefore = repository.ocrWords(ocrPageId)
        val sourcePageUpdatedAt = repository.page(typedPageId)!!.updatedAt
        repository.helper.writableDatabase.delete("outbox", null, null)

        var callbackCount = 0
        var callbackSawCommittedRows = false
        repository.onLocalChange = {
            callbackCount++
            callbackSawCommittedRows = count("outbox") > 0 && count("pages where notebook_id = '$notebookId'") == 2L
        }
        val extractedNotebookId = repository.extractPageRange(notebookId, 1, 2, "Q14 extracted")
        repository.onLocalChange = null

        assertEquals(1, callbackCount)
        assertTrue("grouped outbox callback must observe committed rows", callbackSawCommittedRows)
        assertEquals(sourcePageUpdatedAt, repository.page(typedPageId)!!.updatedAt)
        assertEquals(sourcePagesBefore, repository.pages(notebookId).first())
        assertForeignKeysAreHealthy()

        val extractedPages = repository.pages(extractedNotebookId).first()
        assertEquals(2, extractedPages.size)
        val extractedTypedPageId = extractedPages[0].id
        val extractedOcrPageId = extractedPages[1].id
        assertFalse(extractedPages.any { it.id == typedPageId || it.id == ocrPageId })
        assertEquals(asset.id, extractedPages[0].assetId)
        assertEquals(asset.id, extractedPages[1].assetId)
        assertEquals(0, extractedPages[0].pdfPageIndex)
        assertEquals(1, extractedPages[1].pdfPageIndex)

        val typedHits = repository.search("مميز")
        assertEquals(setOf(typedPageId, extractedTypedPageId), typedHits.filter { it.source == "text" }.map { it.pageId }.toSet())
        assertTrue(typedHits.filter { it.source == "text" }.all { it.notebookId == notebookId || it.notebookId == extractedNotebookId })
        val inkHits = repository.search("handwriting-Q14-source").filter { it.source == "ink" }
        assertEquals(setOf(ocrPageId, extractedOcrPageId), inkHits.map { it.pageId }.toSet())
        val ocrHits = repository.search("ocr-Q14-source").filter { it.source == "ocr" }
        assertEquals(setOf(ocrPageId, extractedOcrPageId), ocrHits.map { it.pageId }.toSet())
        assertTrue(repository.search("stale-q14").none { it.source == "ocr" })

        val extractedTyped = repository.textBlocks(extractedTypedPageId).first().single()
        assertEquals(sourceTyped.content, extractedTyped.content)
        assertEquals(sourceTyped.xPt, extractedTyped.xPt, 0f); assertEquals(sourceTyped.yPt, extractedTyped.yPt, 0f); assertEquals(sourceTyped.wPt, extractedTyped.wPt, 0f)
        assertEquals(sourceTyped.direction, extractedTyped.direction); assertEquals(sourceTyped.fontSizePt, extractedTyped.fontSizePt, 0f)
        assertEquals(sourceTyped.colorArgb, extractedTyped.colorArgb); assertEquals(sourceTyped.rotationDegrees, extractedTyped.rotationDegrees, 0f)

        assertEquals(sourceOcrBefore.map { it.copy(pageId = extractedOcrPageId) }, repository.ocrWords(extractedOcrPageId))
        assertTrue(repository.ocrWords(extractedOcrPageId).none { it.text == "stale-q14-word" })
        val copiedMark = repository.pdfMarks(extractedNotebookId).first().single()
        assertEquals(mark.kind, copiedMark.kind); assertEquals(mark.colorArgb, copiedMark.colorArgb); assertEquals(mark.quads, copiedMark.quads)
        assertEquals(mark.charStart, copiedMark.charStart); assertEquals(mark.charEnd, copiedMark.charEnd); assertEquals(mark.text, copiedMark.text); assertEquals(mark.note, copiedMark.note)
        assertEquals(sourceSha, recognitionAuthority(extractedOcrPageId).first)
        assertEquals(1, recognitionAuthority(extractedOcrPageId).second)

        assertTrue(outboxKeys().contains("notebooks/$extractedNotebookId"))
        assertTrue(outboxKeys().contains("pages/$extractedTypedPageId")); assertTrue(outboxKeys().contains("pages/$extractedOcrPageId"))
        assertTrue(outboxKeys().contains("recognition/$extractedTypedPageId")); assertTrue(outboxKeys().contains("recognition/$extractedOcrPageId"))
        assertFalse(outboxKeys().any { it.endsWith("/$typedPageId") || it.endsWith("/$ocrPageId") })
    }

    @Test
    fun mismatchedRevisionCannotBeAcceptedOrCopiedDuringExtraction() = runBlocking {
        val sourceSha = "q14-negative-source-sha"
        val asset = pdfAsset("q14-negative", sourceSha, pageCount = 1)
        val notebookId = repository.createPdfNotebook("Q14 mismatch", asset, listOf(595f to 842f), null)
        val sourcePageId = repository.pages(notebookId).first().single().id
        repository.replaceOcrWords(sourcePageId, listOf(OcrWord(sourcePageId, 0, "valid-q14", 10f, 20f, 70f, 40f, 0.9f)), "en")
        assertFalse(repository.replaceOcrWordsIfSource(sourcePageId, "q14-wrong-revision", 0,
            listOf(OcrWord(sourcePageId, 0, "wrong-q14", 1f, 2f, 3f, 4f, 0.99f)), "en"))
        assertEquals("valid-q14", repository.ocrWords(sourcePageId).single().text)

        repository.helper.writableDatabase.insertOrThrow("recognition", null, ContentValues().apply {
            put("id", "q14-negative-stale-recognition"); put("page_id", sourcePageId); put("source", "ocr"); put("language", "en")
            put("text", "wrong-q14"); put("updated_at", 1_700_000_000_010L); put("source_sha", "q14-wrong-revision"); put("pdf_page_index", 0)
        })
        val extractedNotebookId = repository.extractPageRange(notebookId, 1, 1, "Q14 mismatch extracted")
        val extractedPageId = repository.pages(extractedNotebookId).first().single().id
        assertEquals("valid-q14", repository.ocrWords(extractedPageId).single().text)
        assertTrue(repository.search("wrong-q14").none { it.source == "ocr" })
        assertTrue(repository.search("valid-q14").any { it.source == "ocr" && it.pageId == extractedPageId })
        assertForeignKeysAreHealthy()
    }

    private fun pdfAsset(name: String, sha: String, pageCount: Int): Asset {
        val file = File(context.cacheDir, "$name-${UUID.randomUUID()}.pdf").apply { writeBytes("%PDF-1.4\n% $name identified fixture\n".toByteArray()) }
        fixtureFiles += file
        return Asset("$name-asset", "pdf", file.absolutePath, file.length(), sha, pageCount, "$name.pdf")
    }

    private fun count(from: String): Long = repository.helper.readableDatabase.rawQuery("select count(*) from $from", null).use { assertTrue(it.moveToFirst()); it.getLong(0) }

    private fun recognitionAuthority(pageId: String): Pair<String, Int> = repository.helper.readableDatabase.rawQuery(
        "select source_sha, pdf_page_index from recognition where page_id = ? and source = 'ocr'", arrayOf(pageId)
    ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) to cursor.getInt(1) }

    private fun outboxKeys(): Set<String> = repository.helper.readableDatabase.rawQuery("select table_name || '/' || row_id from outbox", null).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    private fun assertForeignKeysAreHealthy() {
        assertEquals(1, repository.helper.readableDatabase.rawQuery("pragma foreign_keys", null).use { it.moveToFirst(); it.getInt(0) })
        assertFalse(repository.helper.readableDatabase.rawQuery("pragma foreign_key_check", null).use { it.moveToFirst() })
    }
}
