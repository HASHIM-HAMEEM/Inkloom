package com.hashim.notepad.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import com.hashim.notepad.search.SearchFilter
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.hashim.notepad.search.TextNormalizer
import com.hashim.notepad.search.LibrarySearch
import com.hashim.notepad.search.LibrarySearchDocument
import com.hashim.notepad.pdf.FilePdfOcrManualRepairStore
import com.hashim.notepad.pdf.PdfOcrManualRepairCopy
import com.hashim.notepad.pdf.PdfOcrManualRepairPolicy
import com.hashim.notepad.pdf.PdfOcrManualRepairStore
import com.hashim.notepad.pdf.PdfOcrSourceToken
import org.json.JSONArray
import java.util.UUID

private const val SEARCH_PAGE_SIZE = 256

private data class StoredStrokeBatch(
    val layer: Int,
    val revision: Int,
    val strokeCount: Int,
    val data: ByteArray,
)

private data class StoredTextBlock(
    val x: Float,
    val y: Float,
    val width: Float,
    val direction: String,
    val content: String,
    val fontSizePt: Float,
    val colorArgb: Int?,
    val rotationDegrees: Float,
)

private data class StoredOcrWord(
    val index: Int,
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float,
    val sourceSha: String?,
    val pdfPageIndex: Int?,
)

private data class ManualRepairCopyPlan(
    val copy: PdfOcrManualRepairCopy,
    val sourceWords: List<OcrWord>,
)

internal fun existingSplitPairForSave(
    existingPair: SplitPair?,
    leftNotebookId: String,
    rightNotebookId: String,
): SplitPair? = existingPair?.takeIf {
    (it.leftNotebookId == leftNotebookId && it.rightNotebookId == rightNotebookId) ||
        (it.leftNotebookId == rightNotebookId && it.rightNotebookId == leftNotebookId)
}

class NotePadRepository(
    context: Context,
    databaseName: String = "notepad.db",
    private val manualRepairStore: PdfOcrManualRepairStore = FilePdfOcrManualRepairStore(context),
) {
    internal val helper = NotePadDb(context.applicationContext ?: context, databaseName)
    /** Process-local identity used by OCR publication locks; separate databases must not share a stripe key. */
    internal val publicationDatabaseKey: String = databaseName
    internal fun changed() = notifyChanged()
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val saveStates = SaveStateTracker()

    private fun notifyChanged() { changes.tryEmit(Unit) }

    /** Emits after any committed local repository change so live searches can refresh. */
    fun searchChanges(): Flow<Unit> = changes.asSharedFlow()

    /** Queues a row for the next sync push. */
    private fun mark(table: String, rowId: String) {
        helper.writableDatabase.execSQL("insert or ignore into outbox(table_name, row_id) values (?, ?)", arrayOf(table, rowId))
        onLocalChange?.invoke()
    }

    private fun markInTransaction(db: SQLiteDatabase, table: String, rowId: String) {
        db.execSQL("insert or ignore into outbox(table_name, row_id) values (?, ?)", arrayOf(table, rowId))
    }

    /** Set by the sync layer to schedule a push after local edits. */
    @Volatile var onLocalChange: (() -> Unit)? = null

    /** Per-page state for the editor and save indicator; Saved follows a committed SQLite transaction. */
    fun saveState(pageId: String): kotlinx.coroutines.flow.StateFlow<SaveState> = saveStates.state(pageId)

    /** Call before debounce captures a new editor snapshot. The returned generation belongs to that snapshot. */
    fun markDirty(pageId: String): Long = saveStates.markDirty(pageId)

    companion object {
        @Volatile private var instance: NotePadRepository? = null
        fun get(context: Context): NotePadRepository =
            instance ?: synchronized(this) { instance ?: NotePadRepository(context.applicationContext).also { instance = it } }
    }

    // Subscribe before the initial read. Coalesce bursts while a query is in flight, then
    // suppress equal snapshots so unrelated saves do not recompose these consumers.
    private fun <T> observeSnapshot(load: suspend () -> T): Flow<T> = changes
        .onSubscription { emit(Unit) }.conflate().map { load() }
        .distinctUntilChanged().flowOn(Dispatchers.IO)

    fun notebooks(): Flow<List<Notebook>> = observeSnapshot { loadNotebooks() }

    fun folders(): Flow<List<Folder>> = observeSnapshot { loadFolders() }

    fun tags(): Flow<List<Tag>> = observeSnapshot { loadTags() }

    fun tagsForNotebook(notebookId: String): Flow<List<Tag>> = observeSnapshot { loadTagsForNotebook(notebookId) }

    fun pages(notebookId: String): Flow<List<Page>> = observeSnapshot { loadPages(notebookId) }

    fun notebookCover(notebookId: String): Flow<NotebookCover> = observeSnapshot {
        helper.readableDatabase.rawQuery(
            """select id, notebook_id, sort_key, kind, asset_id, pdf_page_index, width_pt, height_pt,
                      created_at, updated_at, bookmarked, rotation,
                      exists(select 1 from pages pdf where pdf.notebook_id = p.notebook_id
                             and pdf.deleted_at is null and pdf.kind = 'pdf')
               from pages p where notebook_id = ? and deleted_at is null order by sort_key, id limit 1""",
            arrayOf(notebookId),
        ).use { c ->
            if (!c.moveToFirst()) NotebookCover(null, false) else NotebookCover(
                Page(c.getString(0), c.getString(1), c.getDouble(2), PageKind.from(c.getString(3)), c.getStringOrNull(4),
                    if (c.isNull(5)) null else c.getInt(5), c.getFloat(6), c.getFloat(7), c.getLong(8), c.getLong(9), c.getInt(10) != 0, c.getInt(11)),
                c.getInt(12) != 0,
            )
        }
    }

    private fun loadNotebooks(): List<Notebook> = helper.readableDatabase.rawQuery(
        """select n.id, n.title, n.cover_color, n.sort_order, n.created_at, n.updated_at, n.language,
                  (select count(*) from pages p where p.notebook_id = n.id and p.deleted_at is null) as page_count,
                  n.folder_id,
                  (select group_concat(nt.tag_id, ',') from notebook_tags nt where nt.notebook_id = n.id and nt.deleted_at is null) as tag_ids,
                  n.document_kind, n.last_page_index, n.last_opened_at, n.file_asset_id, n.file_mime_type, n.original_filename
           from notebooks n where n.deleted_at is null order by n.updated_at desc""", null
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Notebook(
                    c.getString(0), c.getString(1), c.getStringOrNull(2), c.getString(6), c.getInt(3),
                    c.getLong(4), c.getLong(5), c.getInt(7), c.getStringOrNull(8),
                    c.getStringOrNull(9)?.split(',')?.filter(String::isNotBlank)?.toSet().orEmpty(),
                    c.getString(10), c.getInt(11), if (c.isNull(12)) null else c.getLong(12),
                    c.getStringOrNull(13), c.getStringOrNull(14), c.getStringOrNull(15),
                )
            )
        }
    }

    private fun loadFolders(): List<Folder> = helper.readableDatabase.rawQuery(
        "select id, name, color, sort_order, created_at, updated_at from folders where deleted_at is null order by sort_order, created_at, name collate nocase",
        null,
    ).use { c ->
        buildList { while (c.moveToNext()) add(Folder(c.getString(0), c.getString(1), c.getStringOrNull(2), c.getInt(3), c.getLong(4), c.getLong(5))) }
    }

    private fun loadTags(): List<Tag> = helper.readableDatabase.rawQuery(
        "select id, name, color, created_at, updated_at from tags where deleted_at is null order by name collate nocase",
        null,
    ).use { c ->
        buildList { while (c.moveToNext()) add(Tag(c.getString(0), c.getString(1), c.getStringOrNull(2), c.getLong(3), c.getLong(4))) }
    }

    private fun loadTagsForNotebook(notebookId: String): List<Tag> = helper.readableDatabase.rawQuery(
        """select t.id, t.name, t.color, t.created_at, t.updated_at from tags t
           join notebook_tags nt on nt.tag_id = t.id
           where nt.notebook_id = ? and nt.deleted_at is null and t.deleted_at is null
           order by t.name collate nocase""",
        arrayOf(notebookId),
    ).use { c ->
        buildList { while (c.moveToNext()) add(Tag(c.getString(0), c.getString(1), c.getStringOrNull(2), c.getLong(3), c.getLong(4))) }
    }

    private fun loadPages(notebookId: String, database: SQLiteDatabase = helper.readableDatabase): List<Page> = database.rawQuery(
        """select id, notebook_id, sort_key, kind, asset_id, pdf_page_index, width_pt, height_pt, created_at, updated_at, bookmarked, rotation
           from pages where notebook_id = ? and deleted_at is null order by sort_key, id""", arrayOf(notebookId)
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Page(
                    c.getString(0), c.getString(1), c.getDouble(2), PageKind.from(c.getString(3)), c.getStringOrNull(4),
                    if (c.isNull(5)) null else c.getInt(5), c.getFloat(6), c.getFloat(7), c.getLong(8), c.getLong(9), c.getInt(10) != 0, c.getInt(11)
                )
            )
        }
    }

    suspend fun page(pageId: String): Page? = withContext(Dispatchers.IO) {
        val database = helper.readableDatabase
        database.rawQuery(
            """select id, notebook_id, sort_key, kind, asset_id, pdf_page_index, width_pt, height_pt, created_at, updated_at, bookmarked, rotation
               from pages where id = ?""", arrayOf(pageId)
        ).use { c ->
            if (!c.moveToFirst()) null else Page(
                c.getString(0), c.getString(1), c.getDouble(2), PageKind.from(c.getString(3)), c.getStringOrNull(4),
                if (c.isNull(5)) null else c.getInt(5), c.getFloat(6), c.getFloat(7), c.getLong(8), c.getLong(9), c.getInt(10) != 0, c.getInt(11)
            )
        }
    }

    fun pdfMarks(notebookId: String): Flow<List<PdfMark>> = observeSnapshot { loadPdfMarks(notebookId) }

    /**
     * Captures every database-backed input used by PDF export in one short transaction. The
     * transaction ends before PDFBox opens any source or performs rendering; export therefore has
     * a bounded, coherent input while normal edits remain free to commit during the expensive
     * rendering phase.
     */
    suspend fun pdfExportSnapshot(notebookId: String, pageRange: IntRange? = null): PdfExportSnapshot = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val pages = loadPages(notebookId, db)
            pageRange?.let { require(!it.isEmpty() && it.first >= 0 && it.last < pages.size) { "Invalid PDF page range" } }
            val selectedIds = pages.filterIndexed { index, _ -> pageRange == null || index in pageRange }.mapTo(hashSetOf()) { it.id }
            val paperColor = db.rawQuery(
                "select cover_color from notebooks where id = ?",
                arrayOf(notebookId),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getStringOrNull(0) else null }
            val snapshot = PdfExportSnapshot(
                pages = pages.mapIndexed { pageIndex, page ->
                    val sourceAsset = page.assetId?.takeIf { page.id in selectedIds }?.let { loadAssetForSnapshot(it, db) }
                    PdfExportPageSnapshot(
                        page = page,
                        sourceAsset = sourceAsset,
                        images = if (page.id in selectedIds) loadPageImages(page.id, db) else emptyList(),
                        strokeData = if (page.id in selectedIds) loadStrokeDataForSnapshot(page.id, db) else null,
                        textBlocks = if (page.id in selectedIds) loadTextBlocks(page.id, db) else emptyList(),
                        ocrWords = if (page.id in selectedIds) loadOcrWordsForSnapshot(page, sourceAsset, page.pdfPageIndex ?: pageIndex, db) else emptyList(),
                    )
                },
                marks = loadPdfMarks(notebookId, db).filter { it.pageId in selectedIds },
                paperColor = paperColor,
            )
            db.setTransactionSuccessful()
            snapshot
        } finally {
            db.endTransaction()
        }
    }

    private fun loadAssetForSnapshot(assetId: String, database: SQLiteDatabase): Asset? = database.rawQuery(
        "select id, kind, local_path, byte_size, sha256, page_count, name from assets where id = ?",
        arrayOf(assetId),
    ).use { c ->
        if (!c.moveToFirst()) null else Asset(
            c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getString(4),
            if (c.isNull(5)) null else c.getInt(5), c.getStringOrNull(6),
        )
    }

    private fun loadStrokeDataForSnapshot(pageId: String, database: SQLiteDatabase): ByteArray? = database.rawQuery(
        "select data from stroke_batches where page_id = ? and layer = 0",
        arrayOf(pageId),
    ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }

    private fun loadOcrWordsForSnapshot(
        page: Page,
        sourceAsset: Asset?,
        pageIndex: Int,
        database: SQLiteDatabase,
    ): List<OcrWord> {
        val (where, args) = when {
            page.kind == PageKind.PDF && sourceAsset != null ->
                "page_id = ? and source_sha = ? and pdf_page_index = ?" to arrayOf(page.id, sourceAsset.sha256, pageIndex.toString())
            page.kind != PageKind.PDF ->
                // OCR rows on non-PDF pages are retained only for compatibility with old host fixtures.
                // They have no PDF source authority and are never used by PDF reader/search paths.
                "page_id = ? and source_sha is null and pdf_page_index is null" to arrayOf(page.id)
            else -> return emptyList()
        }
        return database.rawQuery(
            "select page_id, word_index, text, left_pt, top_pt, right_pt, bottom_pt, confidence from ocr_words where $where order by word_index",
            args,
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(
                    OcrWord(
                        c.getString(0), c.getInt(1), c.getString(2), c.getFloat(3), c.getFloat(4),
                        c.getFloat(5), c.getFloat(6), c.getFloat(7),
                    ),
                )
            }
        }
    }

    private fun loadPdfMarks(notebookId: String, database: SQLiteDatabase = helper.readableDatabase): List<PdfMark> = database.rawQuery(
        "select id, notebook_id, page_id, kind, color_argb, quads, char_start, char_end, text, note, created_at, updated_at, deleted from pdf_marks where notebook_id = ? and deleted = 0 order by page_id, created_at",
        arrayOf(notebookId),
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                // A malformed row (missing key or unreadable quads) is skipped rather than taking down every
                // screen that shows this notebook; the database repair and the next sync restore it.
                val id = c.getStringOrNull(0) ?: continue
                val notebook = c.getStringOrNull(1) ?: continue
                val page = c.getStringOrNull(2) ?: continue
                val quads = c.getStringOrNull(5)?.let { raw ->
                    runCatching { JSONArray(raw).let { json -> List(json.length()) { i -> json.getDouble(i).toFloat() } } }.getOrNull()
                } ?: continue
                add(
                    PdfMark(
                        id, notebook, page, PdfMarkKind.from(c.getStringOrNull(3) ?: PdfMarkKind.HIGHLIGHT.db), c.getInt(4),
                        quads,
                        if (c.isNull(6)) null else c.getInt(6), if (c.isNull(7)) null else c.getInt(7),
                        c.getStringOrNull(8).orEmpty(), c.getStringOrNull(9), c.getLong(10), c.getLong(11), c.getInt(12) != 0,
                    ),
                )
            }
        }
    }

    suspend fun savePdfMark(mark: PdfMark) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.insertWithOnConflict("pdf_marks", null, ContentValues().apply {
            put("id", mark.id); put("notebook_id", mark.notebookId); put("page_id", mark.pageId)
            put("kind", mark.kind.db); put("color_argb", mark.colorArgb)
            put("quads", JSONArray(mark.quads.toList()).toString())
            if (mark.charStart == null) putNull("char_start") else put("char_start", mark.charStart)
            if (mark.charEnd == null) putNull("char_end") else put("char_end", mark.charEnd)
            put("text", mark.text); if (mark.note == null) putNull("note") else put("note", mark.note)
            put("created_at", mark.createdAt); put("updated_at", mark.updatedAt); put("deleted", if (mark.deleted) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        mark("pdf_marks", mark.id); notifyChanged()
    }

    suspend fun deletePdfMark(id: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        helper.writableDatabase.update("pdf_marks", ContentValues().apply { put("deleted", 1); put("updated_at", now) }, "id = ?", arrayOf(id))
        mark("pdf_marks", id); notifyChanged()
    }

    suspend fun setPageRotation(pageId: String, rotation: Int) = withContext(Dispatchers.IO) {
        val value = ((rotation % 360) + 360) % 360
        require(value % 90 == 0) { "rotation must be a right angle" }
        helper.writableDatabase.update("pages", ContentValues().apply { put("rotation", value); put("updated_at", System.currentTimeMillis()) }, "id = ?", arrayOf(pageId))
        mark("pages", pageId); notifyChanged()
    }

    suspend fun splitPair(notebookId: String): SplitPair? = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery(
            """select id, left_notebook_id, right_notebook_id, divider_ratio, swapped
               from split_pairs where deleted = 0 and (left_notebook_id = ? or right_notebook_id = ?)
               order by updated_at desc limit 1""",
            arrayOf(notebookId, notebookId),
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                SplitPair(
                    cursor.getString(0),
                    cursor.getString(1),
                    cursor.getString(2),
                    cursor.getFloat(3),
                    cursor.getInt(4) != 0,
                )
            } else null
        }
    }

    suspend fun saveSplitPair(
        leftNotebookId: String,
        rightNotebookId: String,
        dividerRatio: Float = 0.5f,
        swapped: Boolean = false,
    ): SplitPair = withContext(Dispatchers.IO) {
        require(leftNotebookId != rightNotebookId)
        val database = helper.writableDatabase
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        var savedPair: SplitPair? = null
        database.beginTransaction()
        try {
            val existingPair = database.rawQuery(
                """select id, left_notebook_id, right_notebook_id, divider_ratio, swapped
                   from split_pairs
                   where deleted = 0 and ((left_notebook_id = ? and right_notebook_id = ?)
                      or (left_notebook_id = ? and right_notebook_id = ?))
                   order by updated_at desc limit 1""",
                arrayOf(leftNotebookId, rightNotebookId, rightNotebookId, leftNotebookId),
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    SplitPair(
                        cursor.getString(0),
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getFloat(3),
                        cursor.getInt(4) != 0,
                    )
                } else null
            }
            savedPair = existingSplitPairForSave(existingPair, leftNotebookId, rightNotebookId)
            if (savedPair == null) {
                val replaced = database.rawQuery(
                    "select id from split_pairs where deleted = 0 and (left_notebook_id in (?, ?) or right_notebook_id in (?, ?))",
                    arrayOf(leftNotebookId, rightNotebookId, leftNotebookId, rightNotebookId),
                ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
                replaced.forEach { pairId ->
                    database.execSQL(
                        "update split_pairs set deleted = 1, updated_at = max(updated_at + 1, ?) where id = ?",
                        arrayOf(now, pairId),
                    )
                    mark("split_pairs", pairId)
                }
                database.insertOrThrow("split_pairs", null, ContentValues().apply {
                    put("id", id)
                    put("left_notebook_id", leftNotebookId)
                    put("right_notebook_id", rightNotebookId)
                    put("divider_ratio", dividerRatio.coerceIn(0.33f, 0.67f))
                    put("swapped", if (swapped) 1 else 0)
                    put("updated_at", now)
                })
                savedPair = SplitPair(
                    id,
                    leftNotebookId,
                    rightNotebookId,
                    dividerRatio.coerceIn(0.33f, 0.67f),
                    swapped,
                )
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        val result = checkNotNull(savedPair)
        mark("split_pairs", result.id)
        notifyChanged()
        result
    }

    /** Exit side-by-side permanently; keep documents, pages and audio untouched. */
    suspend fun closeSplitPair(notebookId: String) = withContext(Dispatchers.IO) {
        val database = helper.writableDatabase
        database.beginTransaction()
        try {
            val ids = database.rawQuery(
                "select id from split_pairs where deleted = 0 and (left_notebook_id = ? or right_notebook_id = ?)",
                arrayOf(notebookId, notebookId),
            ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            ids.forEach { id ->
                database.execSQL(
                    "update split_pairs set deleted = 1, updated_at = max(updated_at + 1, ?) where id = ? and deleted = 0",
                    arrayOf(System.currentTimeMillis(), id),
                )
                mark("split_pairs", id)
            }
            database.setTransactionSuccessful()
        } finally { database.endTransaction() }
        notifyChanged()
    }

    suspend fun updateSplitPair(id: String, dividerRatio: Float, swapped: Boolean) = withContext(Dispatchers.IO) {
        helper.writableDatabase.update(
            "split_pairs",
            ContentValues().apply {
                put("divider_ratio", dividerRatio.coerceIn(0.33f, 0.67f))
                put("swapped", if (swapped) 1 else 0)
                put("updated_at", System.currentTimeMillis())
            },
            "id = ? and deleted = 0",
            arrayOf(id),
        )
        mark("split_pairs", id)
    }

    suspend fun setPageBookmarked(pageId: String, bookmarked: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        helper.writableDatabase.update(
            "pages",
            ContentValues().apply { put("bookmarked", if (bookmarked) 1 else 0); put("updated_at", now) },
            "id = ? and deleted_at is null",
            arrayOf(pageId),
        )
        mark("pages", pageId)
        notifyChanged()
    }

    suspend fun createNotebook(title: String, coverColor: String?, folderId: String? = null): String = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        helper.writableDatabase.insertOrThrow("notebooks", null, ContentValues().apply {
            put("id", id); put("title", title); put("cover_color", coverColor); put("sort_order", 0); put("folder_id", folderId)
            put("document_kind", "notes")
            put("created_at", now); put("updated_at", now)
        })
        mark("notebooks", id); notifyChanged(); id
    }

    suspend fun createFolder(name: String, color: String? = null): String = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Folder name cannot be empty" }
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        helper.writableDatabase.insertOrThrow("folders", null, ContentValues().apply {
            put("id", id); put("name", cleanName); put("color", color); put("sort_order", 0)
            put("created_at", now); put("updated_at", now)
        })
        mark("folders", id); notifyChanged(); id
    }

    suspend fun renameFolder(id: String, name: String, color: String? = null) = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Folder name cannot be empty" }
        val now = System.currentTimeMillis()
        helper.writableDatabase.update("folders", ContentValues().apply { put("name", cleanName); put("color", color); put("updated_at", now) }, "id = ? and deleted_at is null", arrayOf(id))
        mark("folders", id); notifyChanged()
    }

    suspend fun deleteFolder(id: String) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val folderIsActive = db.rawQuery(
                "select 1 from folders where id = ? and deleted_at is null limit 1",
                arrayOf(id),
            ).use { it.moveToFirst() }
            if (folderIsActive) {
                val notebooks = db.rawQuery("select id from notebooks where folder_id = ?", arrayOf(id)).use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(0)) }
                }
                db.execSQL(
                    "update notebooks set folder_id = null, updated_at = max(updated_at + 1, ?) where folder_id = ?",
                    arrayOf<Any>(now, id),
                )
                notebooks.forEach { mark("notebooks", it) }
                db.execSQL(
                    "update folders set deleted_at = ?, updated_at = max(updated_at + 1, ?) where id = ? and deleted_at is null",
                    arrayOf<Any>(now, now, id),
                )
                mark("folders", id)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    suspend fun moveNotebookToFolder(notebookId: String, folderId: String?) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            if (folderId != null) {
                val active = db.rawQuery("select 1 from folders where id = ? and deleted_at is null LIMIT 1", arrayOf(folderId)).use { it.moveToFirst() }
                require(active) { "Folder does not exist" }
            }
            val now = System.currentTimeMillis()
            val changed = db.update("notebooks", ContentValues().apply {
                if (folderId == null) putNull("folder_id") else put("folder_id", folderId)
                put("updated_at", now)
            }, "id = ? and deleted_at is null", arrayOf(notebookId))
            require(changed == 1) { "Notebook is no longer available" }
            mark("notebooks", notebookId)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    suspend fun setReadingPosition(notebookId: String, pageIndex: Int) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        db.update("notebooks", ContentValues().apply {
            put("last_page_index", pageIndex.coerceAtLeast(0))
            put("last_opened_at", now)
        }, "id = ? and deleted_at is null", arrayOf(notebookId))
        mark("notebooks", notebookId)
        notifyChanged()
    }

    suspend fun createPdfNotebook(title: String, asset: Asset, pageSizesPt: List<Pair<Float, Float>>, folderId: String?): String =
        withContext(Dispatchers.IO) {
            require(pageSizesPt.isNotEmpty()) { "PDF has no pages" }
            val db = helper.writableDatabase
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                db.insertOrThrow("notebooks", null, ContentValues().apply {
                    put("id", id); put("title", title); put("folder_id", folderId); put("document_kind", "pdf")
                    put("cover_color", "#EEE9DF"); put("sort_order", 0); put("created_at", now); put("updated_at", now)
                })
                mark("notebooks", id)
                insertAsset(db, asset, now)
                var sortKey = 0.0
                pageSizesPt.forEachIndexed { index, (width, height) ->
                    sortKey += 1.0
                    val pageId = UUID.randomUUID().toString()
                    db.insertOrThrow("pages", null, ContentValues().apply {
                        put("id", pageId); put("notebook_id", id); put("sort_key", sortKey); put("kind", PageKind.PDF.db)
                        put("asset_id", asset.id); put("pdf_page_index", index); put("width_pt", width); put("height_pt", height)
                        put("created_at", now); put("updated_at", now)
                    })
                    mark("pages", pageId)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            notifyChanged()
            id
        }

    suspend fun createFileNotebook(title: String, asset: Asset, mimeType: String, originalFilename: String, folderId: String?): String =
        withContext(Dispatchers.IO) {
            val db = helper.writableDatabase
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                db.insertOrThrow("notebooks", null, ContentValues().apply {
                    put("id", id); put("title", title); put("folder_id", folderId); put("document_kind", "file")
                    put("file_asset_id", asset.id); put("file_mime_type", mimeType); put("original_filename", originalFilename)
                    put("sort_order", 0); put("created_at", now); put("updated_at", now)
                })
                mark("notebooks", id)
                insertAsset(db, asset, now)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            notifyChanged()
            id
        }

    suspend fun createImageNotebook(title: String, images: List<ImportedImageContent>, folderId: String?): String =
        withContext(Dispatchers.IO) {
            require(images.isNotEmpty()) { "No images selected" }
            val db = helper.writableDatabase
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                db.insertOrThrow("notebooks", null, ContentValues().apply {
                    put("id", id); put("title", title); put("folder_id", folderId); put("document_kind", "notes")
                    put("cover_color", "#F1E8D8"); put("sort_order", 0); put("created_at", now); put("updated_at", now)
                })
                mark("notebooks", id)
                images.forEachIndexed { index, image ->
                    insertAsset(db, image.asset, now)
                    val pageId = UUID.randomUUID().toString()
                    db.insertOrThrow("pages", null, ContentValues().apply {
                        put("id", pageId); put("notebook_id", id); put("sort_key", index + 1.0); put("kind", PageKind.BLANK.db)
                        put("width_pt", 595f); put("height_pt", 842f); put("created_at", now); put("updated_at", now)
                    })
                    mark("pages", pageId)
                    val imageId = UUID.randomUUID().toString()
                    db.insertOrThrow("page_images", null, ContentValues().apply {
                        put("id", imageId); put("page_id", pageId); put("asset_id", image.asset.id)
                        put("x_pt", image.xPt); put("y_pt", image.yPt); put("w_pt", image.widthPt); put("h_pt", image.heightPt)
                        put("updated_at", now)
                    })
                    mark("page_images", imageId)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            notifyChanged()
            id
        }

    private fun insertAsset(db: SQLiteDatabase, asset: Asset, now: Long) {
        db.insertOrThrow("assets", null, ContentValues().apply {
            put("id", asset.id); put("kind", asset.kind); put("local_path", asset.localPath); put("byte_size", asset.byteSize)
            put("sha256", asset.sha256); if (asset.pageCount == null) putNull("page_count") else put("page_count", asset.pageCount)
            put("name", asset.name); put("created_at", now)
        })
        mark("assets", asset.id)
    }

    suspend fun createTag(name: String): String = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Tag name cannot be empty" }
        val db = helper.writableDatabase
        db.beginTransaction()
        val id = try {
            val existing = db.rawQuery(
                "select id from tags where name = ? collate nocase and deleted_at is null limit 1",
                arrayOf(cleanName),
            ).use { if (it.moveToFirst()) it.getString(0) else null }
            if (existing != null) {
                db.setTransactionSuccessful()
                return@withContext existing
            }
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            db.insertOrThrow("tags", null, ContentValues().apply {
                put("id", id); put("name", cleanName); putNull("color"); put("created_at", now); put("updated_at", now)
            })
            mark("tags", id)
            db.setTransactionSuccessful()
            id
        } finally {
            db.endTransaction()
        }
        notifyChanged()
        id
    }

    suspend fun deleteTag(id: String) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val links = db.rawQuery("select id from notebook_tags where tag_id = ? and deleted_at is null", arrayOf(id)).use { c ->
                buildList { while (c.moveToNext()) add(c.getString(0)) }
            }
            db.update("notebook_tags", ContentValues().apply { put("deleted_at", now); put("updated_at", now) }, "tag_id = ? and deleted_at is null", arrayOf(id))
            links.forEach { mark("notebook_tags", it) }
            db.update("tags", ContentValues().apply { put("deleted_at", now); put("updated_at", now) }, "id = ?", arrayOf(id))
            mark("tags", id)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    suspend fun setNotebookTags(notebookId: String, tagIds: Set<String>) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val activeTags = db.rawQuery("select id from tags where deleted_at is null", null).use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(0)) }
            }
            require(activeTags.containsAll(tagIds)) { "A selected tag no longer exists" }
            data class Link(val id: String, val tagId: String, val deleted: Boolean)
            val links = db.rawQuery(
                "select id, tag_id, deleted_at from notebook_tags where notebook_id = ?",
                arrayOf(notebookId),
            ).use { c ->
                buildList { while (c.moveToNext()) add(Link(c.getString(0), c.getString(1), !c.isNull(2))) }
            }
            val now = System.currentTimeMillis()
            links.filter { !it.deleted && it.tagId !in tagIds }.forEach { link ->
                db.update("notebook_tags", ContentValues().apply { put("deleted_at", now); put("updated_at", now) }, "id = ?", arrayOf(link.id))
                mark("notebook_tags", link.id)
            }
            tagIds.forEach { tagId ->
                val link = links.firstOrNull { it.tagId == tagId }
                if (link == null) {
                    val id = UUID.randomUUID().toString()
                    db.insertOrThrow("notebook_tags", null, ContentValues().apply {
                        put("id", id); put("notebook_id", notebookId); put("tag_id", tagId)
                        put("updated_at", now); putNull("deleted_at")
                    })
                    mark("notebook_tags", id)
                } else if (link.deleted) {
                    db.update("notebook_tags", ContentValues().apply { putNull("deleted_at"); put("updated_at", now) }, "id = ?", arrayOf(link.id))
                    mark("notebook_tags", link.id)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    fun textBlocks(pageId: String): Flow<List<TextBlock>> = observeSnapshot { loadTextBlocks(pageId) }

    fun pageImages(pageId: String): Flow<List<PageImage>> = observeSnapshot { loadPageImages(pageId) }

    private fun loadPageImages(pageId: String, database: SQLiteDatabase = helper.readableDatabase): List<PageImage> = database.rawQuery(
        """select i.id, i.page_id, i.asset_id, i.x_pt, i.y_pt, i.w_pt, i.h_pt, i.updated_at, a.local_path
           from page_images i join assets a on a.id = i.asset_id
           where i.page_id = ? and i.deleted_at is null order by i.updated_at, i.id""",
        arrayOf(pageId),
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                PageImage(c.getString(0), c.getString(1), c.getString(2), c.getFloat(3), c.getFloat(4),
                    c.getFloat(5), c.getFloat(6), c.getLong(7), c.getString(8))
            )
        }
    }

    private fun loadTextBlocks(pageId: String, database: SQLiteDatabase = helper.readableDatabase): List<TextBlock> = database.rawQuery(
        "select id, page_id, x_pt, y_pt, w_pt, direction, content, updated_at, font_size_pt, color_argb, rotation_degrees from text_blocks where page_id = ? and deleted_at is null order by y_pt", arrayOf(pageId)
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                TextBlock(
                    c.getString(0), c.getString(1), c.getFloat(2), c.getFloat(3), c.getFloat(4),
                    c.getString(5), c.getString(6), c.getLong(7), c.getFloat(8),
                    if (c.isNull(9)) null else c.getInt(9),
                    c.getFloat(10),
                ),
            )
        }
    }

    suspend fun addTextBlock(
        pageId: String,
        xPt: Float,
        yPt: Float,
        wPt: Float,
        content: String,
        fontSizePt: Float = 12f,
        colorArgb: Int? = null,
        rotationDegrees: Float = 0f,
    ): String = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        helper.writableDatabase.insertOrThrow("text_blocks", null, ContentValues().apply {
            put("id", id); put("page_id", pageId); put("x_pt", xPt); put("y_pt", yPt); put("w_pt", wPt); put("direction", "auto"); put("content", content); put("font_size_pt", fontSizePt)
            if (colorArgb == null) putNull("color_argb") else put("color_argb", colorArgb)
            put("rotation_degrees", rotationDegrees)
            put("updated_at", System.currentTimeMillis())
        })
        mark("text_blocks", id); indexTextBlocks(pageId); notifyChanged(); id
    }

    suspend fun replacePageTextBlocks(pageId: String, blocks: List<TextBlock>, generation: Long? = null): Boolean = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        val retainedIds = blocks.mapTo(hashSetOf()) { it.id }
        try {
            val saveGeneration = generation?.let { saveStates.begin(pageId, it) }
            val applied = saveStates.withSerializedWrite(pageId, generation) {
                db.beginTransaction()
                try {
                    val removedIds = db.rawQuery(
                        "select id from text_blocks where page_id = ? and deleted_at is null",
                        arrayOf(pageId),
                    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) }.filterNot(retainedIds::contains) }
                    removedIds.forEach { id ->
                        db.update("text_blocks", ContentValues().apply { put("deleted_at", now); put("updated_at", now) }, "id = ?", arrayOf(id))
                        markInTransaction(db, "text_blocks", id)
                    }
                    blocks.forEach { block ->
                        db.insertWithOnConflict("text_blocks", null, ContentValues().apply {
                            put("id", block.id); put("page_id", pageId); put("x_pt", block.xPt); put("y_pt", block.yPt)
                            put("w_pt", block.wPt); put("direction", block.direction); put("content", block.content)
                            put("font_size_pt", block.fontSizePt)
                            if (block.colorArgb == null) putNull("color_argb") else put("color_argb", block.colorArgb)
                            put("rotation_degrees", block.rotationDegrees)
                            putNull("deleted_at"); put("updated_at", now)
                        }, SQLiteDatabase.CONFLICT_REPLACE)
                        markInTransaction(db, "text_blocks", block.id)
                    }
                    indexTextBlocks(pageId)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            if (applied == null) return@withContext false
            if (saveGeneration != null) saveStates.success(pageId, saveGeneration)
        } catch (failure: Throwable) {
            generation?.let { saveStates.failure(pageId, it, failure) }
            throw failure
        }
        notifyChanged()
        true
    }

    suspend fun updateTextBlock(
        id: String,
        pageId: String,
        content: String? = null,
        xPt: Float? = null,
        yPt: Float? = null,
        rotationDegrees: Float? = null,
    ) = withContext(Dispatchers.IO) {
        helper.writableDatabase.update("text_blocks", ContentValues().apply {
            content?.let { put("content", it) }
            xPt?.let { put("x_pt", it) }
            yPt?.let { put("y_pt", it) }
            rotationDegrees?.let { put("rotation_degrees", it) }
            put("updated_at", System.currentTimeMillis())
        }, "id = ?", arrayOf(id))
        mark("text_blocks", id); indexTextBlocks(pageId); notifyChanged()
    }

    suspend fun deleteTextBlock(id: String, pageId: String) = withContext(Dispatchers.IO) {
        helper.writableDatabase.update("text_blocks", ContentValues().apply { put("deleted_at", System.currentTimeMillis()); put("updated_at", System.currentTimeMillis()) }, "id = ?", arrayOf(id))
        mark("text_blocks", id); indexTextBlocks(pageId); notifyChanged()
    }

    /** Keeps typed text searchable alongside recognised handwriting. */
    private fun indexTextBlocks(
        pageId: String,
        database: SQLiteDatabase = helper.writableDatabase,
        outboxInTransaction: Boolean = false,
    ) {
        val text = loadTextBlocks(pageId, database).joinToString("\n") { it.content }
        database.delete("recognition", "page_id = ? and source = 'text'", arrayOf(pageId))
        if (text.isNotBlank()) database.insertOrThrow("recognition", null, ContentValues().apply {
            put("id", UUID.randomUUID().toString()); put("page_id", pageId); put("source", "text"); put("text", text); put("updated_at", System.currentTimeMillis())
        })
        if (outboxInTransaction) markInTransaction(database, "recognition", pageId) else mark("recognition", pageId)
    }

    suspend fun setNotebookPaper(id: String, hex: String) = withContext(Dispatchers.IO) {
        helper.writableDatabase.update("notebooks", ContentValues().apply { put("cover_color", hex); put("updated_at", System.currentTimeMillis()) }, "id = ?", arrayOf(id))
        mark("notebooks", id); notifyChanged()
    }

    suspend fun setNotebookLanguage(id: String, language: String) = withContext(Dispatchers.IO) {
        helper.writableDatabase.update("notebooks", ContentValues().apply { put("language", language); put("updated_at", System.currentTimeMillis()) }, "id = ?", arrayOf(id))
        mark("notebooks", id); notifyChanged()
    }

    suspend fun saveRecognition(pageId: String, source: String, language: String?, text: String) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("recognition", "page_id = ? and source = ?", arrayOf(pageId, source))
            if (text.isNotBlank()) db.insertOrThrow("recognition", null, ContentValues().apply {
                put("id", UUID.randomUUID().toString()); put("page_id", pageId); put("source", source); put("language", language)
                put("text", text); put("updated_at", System.currentTimeMillis())
            })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        mark("recognition", pageId); notifyChanged()
    }

    /** Bulk inference must not publish text for ink replaced during an edit, restore or sync. */
    suspend fun saveInkRecognitionIfUnchanged(
        pageId: String,
        expectedStrokes: ByteArray,
        language: String,
        text: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val current = loadStrokeDataForSnapshot(pageId, db)
            if (current == null || !expectedStrokes.contentEquals(current)) return@withContext false
            db.delete("recognition", "page_id = ? and source = 'ink'", arrayOf(pageId))
            if (text.isNotBlank()) db.insertOrThrow("recognition", null, ContentValues().apply {
                put("id", UUID.randomUUID().toString()); put("page_id", pageId); put("source", "ink")
                put("language", language); put("text", text); put("updated_at", System.currentTimeMillis())
            })
            markInTransaction(db, "recognition", pageId)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        runCatching { onLocalChange?.invoke() }
        notifyChanged()
        true
    }

    /** Records the newest editor recognition revision before inference starts. */
    fun recordRecognitionRevision(pageId: String, revision: Long) {
        helper.writableDatabase.insertWithOnConflict(
            "recognition_revisions",
            null,
            ContentValues().apply { put("page_id", pageId); put("revision", revision) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    /** Revoke only this editor's token; another pane may already own a newer request. */
    fun invalidateRecognitionRevision(pageId: String, expectedRevision: Long, replacementRevision: Long) {
        helper.writableDatabase.update(
            "recognition_revisions",
            ContentValues().apply { put("revision", replacementRevision) },
            "page_id = ? and revision = ?",
            arrayOf(pageId, expectedRevision.toString()),
        )
    }

    /** Publishes recognition only when no newer editor request has claimed the page. */
    suspend fun saveRecognitionIfCurrent(
        pageId: String,
        revision: Long,
        source: String,
        language: String?,
        text: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val current = db.rawQuery(
                "select revision from recognition_revisions where page_id = ?",
                arrayOf(pageId),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
            if (current != revision) return@withContext false
            db.delete("recognition", "page_id = ? and source = ?", arrayOf(pageId, source))
            if (text.isNotBlank()) db.insertOrThrow("recognition", null, ContentValues().apply {
                put("id", UUID.randomUUID().toString()); put("page_id", pageId); put("source", source); put("language", language)
                put("text", text); put("updated_at", System.currentTimeMillis())
            })
            db.setTransactionSuccessful()
            mark("recognition", pageId)
            notifyChanged()
            true
        } finally { db.endTransaction() }
    }

    /** Reads only OCR accepted for this exact PDF source revision and printed page index. */
    suspend fun ocrWords(pageId: String, sourceSha: String, pageIndex: Int): List<OcrWord> = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery(
            "select page_id, word_index, text, left_pt, top_pt, right_pt, bottom_pt, confidence from ocr_words where page_id = ? and source_sha = ? and pdf_page_index = ? order by word_index",
            arrayOf(pageId, sourceSha, pageIndex.toString()),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    OcrWord(
                        cursor.getString(0), cursor.getInt(1), cursor.getString(2), cursor.getFloat(3),
                        cursor.getFloat(4), cursor.getFloat(5), cursor.getFloat(6), cursor.getFloat(7),
                    ),
                )
            }
        }
    }

    /**
     * Compatibility read for existing repository callers. It resolves the page's current PDF
     * source inside the same database, so it cannot expose OCR from an obsolete same-ID asset.
     * Non-PDF fixtures may still read only explicitly provenance-unknown rows.
     */
    suspend fun ocrWords(pageId: String): List<OcrWord> = withContext(Dispatchers.IO) {
        val db = helper.readableDatabase
        val source = currentPdfSource(db, pageId)
        val (where, args) = if (source != null) {
            "page_id = ? and source_sha = ? and pdf_page_index = ?" to arrayOf(pageId, source.first, source.second.toString())
        } else {
            "page_id = ? and source_sha is null and pdf_page_index is null" to arrayOf(pageId)
        }
        db.rawQuery(
            "select page_id, word_index, text, left_pt, top_pt, right_pt, bottom_pt, confidence from ocr_words where $where order by word_index",
            args,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    OcrWord(
                        cursor.getString(0), cursor.getInt(1), cursor.getString(2), cursor.getFloat(3),
                        cursor.getFloat(4), cursor.getFloat(5), cursor.getFloat(6), cursor.getFloat(7),
                    ),
                )
            }
        }
    }

    /**
     * Compatibility entry point for existing import/instrumentation callers. It resolves the current
     * page asset inside the same database and writes that exact identity; PDF rows can never be
     * written as provenance-unknown through this API. Non-PDF compatibility fixtures retain null
     * provenance because they are outside the PDF OCR authority.
     */
    suspend fun replaceOcrWords(pageId: String, words: List<OcrWord>, language: String) = withContext(Dispatchers.IO) {
        validateOcrWords(pageId, words)
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val source = currentPdfSource(db, pageId)
            replaceOcrWordsInTransaction(db, pageId, source?.first, source?.second, words, language)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    /**
     * Worker acceptance boundary. The page's current asset SHA and PDF page index are checked while
     * the OCR rows and derived recognition row are replaced, so a same-ID sync revision cannot
     * accept a candidate rendered from an older file. When expectedWords is supplied, a false result
     * also means another publication changed the current words; every newer row remains untouched.
     */
    suspend fun replaceOcrWordsIfSource(
        pageId: String,
        sourceSha: String,
        pageIndex: Int,
        words: List<OcrWord>,
        language: String,
        expectedWords: List<OcrWord>? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        validateOcrWords(pageId, words)
        expectedWords?.let { validateOcrWords(pageId, it) }
        val db = helper.writableDatabase
        var applied = false
        db.beginTransaction()
        try {
            if (currentPdfSource(db, pageId) == (sourceSha to pageIndex) &&
                (expectedWords == null || ocrWordsMatch(
                    loadOcrWordsForSource(db, pageId, sourceSha, pageIndex),
                    expectedWords,
                ))
            ) {
                replaceOcrWordsInTransaction(db, pageId, sourceSha, pageIndex, words, language)
                applied = true
                db.setTransactionSuccessful()
            }
        } finally {
            db.endTransaction()
        }
        if (applied) notifyChanged()
        applied
    }

    private fun currentPdfSource(db: SQLiteDatabase, pageId: String): Pair<String, Int>? =
        currentPdfSourceToken(db, pageId)?.let { it.sourceSha256 to it.pageIndex }

    private fun currentPdfSourceToken(db: SQLiteDatabase, pageId: String): PdfOcrSourceToken? = db.rawQuery(
        "select a.id, a.sha256, p.pdf_page_index from pages p join assets a on a.id = p.asset_id where p.id = ? and p.kind = ? and p.pdf_page_index is not null",
        arrayOf(pageId, PageKind.PDF.db),
    ).use { c ->
        if (!c.moveToFirst()) null else PdfOcrSourceToken(c.getString(0), c.getString(1), c.getInt(2))
    }

    /** File staging is deliberately completed before duplicate/extract begins its SQLite write transaction. */
    private suspend fun stageManualRepairCopy(sourcePageId: String, destinationPageId: String): ManualRepairCopyPlan? {
        val db = helper.readableDatabase
        val source = currentPdfSourceToken(db, sourcePageId) ?: return null
        val words = loadOcrWordsForSource(db, sourcePageId, source.sourceSha256, source.pageIndex)
        if (words.isEmpty()) return null
        val copy = manualRepairStore.stageAcceptedCopy(sourcePageId, destinationPageId, source, words) ?: return null
        return ManualRepairCopyPlan(copy, words)
    }

    private suspend fun discardManualRepairCopies(plans: Iterable<ManualRepairCopyPlan>) {
        withContext(NonCancellable) {
            plans.forEach {
                try {
                    manualRepairStore.discardAcceptedCopy(it.copy)
                } catch (_: Throwable) {
                    // Cleanup is best effort and must not hide the original transaction/staging error.
                }
            }
        }
    }

    /** Publishes all fresh destination authorities before any destination/outbox SQL is attempted. */
    private suspend fun publishManualRepairCopies(plans: List<ManualRepairCopyPlan>) {
        try {
            plans.forEach { plan ->
                check(manualRepairStore.publishAcceptedCopy(plan.copy, plan.sourceWords)) {
                    "Manual OCR authority publication was not accepted"
                }
            }
        } catch (error: Throwable) {
            // Every plan is an owner-tracked cleanup candidate, including the plan whose publish
            // call returned false or threw after partially writing its marker.
            discardManualRepairCopies(plans)
            throw error
        }
    }

    private suspend fun finalizeManualRepairCopies(plans: Iterable<ManualRepairCopyPlan>) {
        withContext(NonCancellable) {
            plans.forEach { plan ->
                runCatching { manualRepairStore.finalizeAcceptedCopy(plan.copy) }
            }
        }
    }

    /** Must run on the transaction database: this is the source/word CAS for a staged proof. */
    private fun verifyManualRepairCopy(db: SQLiteDatabase, sourcePageId: String, plan: ManualRepairCopyPlan) {
        require(PdfOcrManualRepairPolicy.wordsDigest(plan.sourceWords) == plan.copy.wordsDigest) {
            "Staged manual OCR word proof is malformed"
        }
        require(currentPdfSourceToken(db, sourcePageId) == plan.copy.source) {
            "PDF source changed while manual OCR authority was being copied"
        }
        require(ocrWordsMatch(
            loadOcrWordsForSource(db, sourcePageId, plan.copy.source.sourceSha256, plan.copy.source.pageIndex),
            plan.sourceWords,
        )) { "OCR words changed while manual OCR authority was being copied" }
    }

    private fun verifyManualRepairDestination(db: SQLiteDatabase, plan: ManualRepairCopyPlan) {
        val copiedWords = loadOcrWordsForSource(
            db,
            plan.copy.destinationPageId,
            plan.copy.source.sourceSha256,
            plan.copy.source.pageIndex,
        )
        require(PdfOcrManualRepairPolicy.wordsDigest(copiedWords) == plan.copy.wordsDigest &&
            ocrWordsMatch(copiedWords, plan.sourceWords)) {
            "Copied OCR words do not match staged manual OCR authority"
        }
    }

    private fun loadOcrWordsForSource(
        db: SQLiteDatabase,
        pageId: String,
        sourceSha: String,
        pageIndex: Int,
    ): List<OcrWord> = db.rawQuery(
        "select page_id, word_index, text, left_pt, top_pt, right_pt, bottom_pt, confidence from ocr_words where page_id = ? and source_sha = ? and pdf_page_index = ? order by word_index",
        arrayOf(pageId, sourceSha, pageIndex.toString()),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(
                OcrWord(
                    cursor.getString(0), cursor.getInt(1), cursor.getString(2), cursor.getFloat(3),
                    cursor.getFloat(4), cursor.getFloat(5), cursor.getFloat(6), cursor.getFloat(7),
                ),
            )
        }
    }

    /** DB replacement canonicalizes indexes; CAS must compare that canonical sequence, not caller order/indexes. */
    private fun ocrWordsMatch(actual: List<OcrWord>, expected: List<OcrWord>): Boolean {
        val actualCanonical = actual.sortedBy(OcrWord::index)
        val expectedCanonical = expected.sortedBy(OcrWord::index)
        if (actualCanonical.size != expectedCanonical.size) return false
        return actualCanonical.zip(expectedCanonical).all { (left, right) ->
            left.text == right.text &&
                left.left.toBits() == right.left.toBits() &&
                left.top.toBits() == right.top.toBits() &&
                left.right.toBits() == right.right.toBits() &&
                left.bottom.toBits() == right.bottom.toBits() &&
                left.confidence.toBits() == right.confidence.toBits()
        }
    }

    private fun validateOcrWords(pageId: String, words: List<OcrWord>) {
        require(words.all { word ->
            word.pageId == pageId &&
                word.left.isFinite() && word.top.isFinite() &&
                word.right.isFinite() && word.bottom.isFinite() &&
                word.confidence.isFinite()
        }) { "OCR words must belong to page and contain finite values" }
    }

    private fun replaceOcrWordsInTransaction(
        db: SQLiteDatabase,
        pageId: String,
        sourceSha: String?,
        pageIndex: Int?,
        words: List<OcrWord>,
        language: String,
    ) {
        db.delete("ocr_words", "page_id = ?", arrayOf(pageId))
        words.sortedBy(OcrWord::index).forEachIndexed { index, word ->
            db.insertOrThrow(
                "ocr_words",
                null,
                ContentValues().apply {
                    put("page_id", pageId)
                    put("word_index", index)
                    put("text", word.text)
                    put("left_pt", word.left)
                    put("top_pt", word.top)
                    put("right_pt", word.right)
                    put("bottom_pt", word.bottom)
                    put("confidence", word.confidence)
                    if (sourceSha == null || pageIndex == null) {
                        putNull("source_sha")
                        putNull("pdf_page_index")
                    } else {
                        put("source_sha", sourceSha)
                        put("pdf_page_index", pageIndex)
                    }
                },
            )
        }
        db.delete("recognition", "page_id = ? and source = 'ocr'", arrayOf(pageId))
        val recognizedText = words.sortedBy(OcrWord::index).joinToString(" ") { it.text }
        if (recognizedText.isNotBlank()) {
            db.insertOrThrow(
                "recognition",
                null,
                ContentValues().apply {
                    put("id", UUID.randomUUID().toString())
                    put("page_id", pageId)
                    put("source", "ocr")
                    put("language", language)
                    put("text", recognizedText)
                    put("updated_at", System.currentTimeMillis())
                    if (sourceSha == null || pageIndex == null) {
                        putNull("source_sha")
                        putNull("pdf_page_index")
                    } else {
                        put("source_sha", sourceSha)
                        put("pdf_page_index", pageIndex)
                    }
                },
            )
        }
    }

    suspend fun recognizedText(pageId: String): String? = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery("select text from recognition where page_id = ? and source = 'ink'", arrayOf(pageId)).use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }

    suspend fun search(query: String): List<SearchHit> = searchResults(query).hits

    suspend fun searchResults(query: String): SearchResults = withContext(Dispatchers.IO) {
        val q = TextNormalizer.normalize(query).text
        if (q.isEmpty()) return@withContext SearchResults(emptyList(), 0)
        val database = helper.readableDatabase
        val buckets = SearchFilter.entries.associateWith { ArrayList<SearchHit>() }
        val counts = SearchFilter.entries.associateWith { 0 }.toMutableMap()
        fun addMatch(hit: SearchHit) {
            for (filter in SearchFilter.entries) {
                if (!filter.accepts(hit)) continue
                counts[filter] = counts.getValue(filter) + 1
                val bucket = buckets.getValue(filter)
                if (bucket.size < SearchResults.MAX_DISPLAY_RESULTS) bucket += hit
            }
        }
        fun snippet(text: String): String {
            val normalized = TextNormalizer.normalize(text)
            val at = normalized.text.indexOf(q)
            if (at < 0) return ""
            val (start, end) = normalized.sourceRange(text, at, at + q.length)
            return text.substring((start - 40).coerceAtLeast(0), (end + 60).coerceAtMost(text.length)).replace('\n', ' ')
        }
        val titleMatches = LibrarySearch.findMatches(
            query,
            loadNotebooks().map { LibrarySearchDocument(it.id, it.title, it.originalFilename) },
        )
        // Build page positions once. Counting predecessors for every recognition row made
        // search quadratic on long notebooks, even when the query matched no content.
        val firstPageByNotebook = mutableMapOf<String, Pair<String, Int>>()
        val pagePositions = mutableMapOf<String, Int>()
        database.rawQuery(
            "select id, notebook_id from pages where deleted_at is null order by notebook_id, sort_key, id",
            emptyArray(),
        ).use { cursor ->
            var notebookId: String? = null
            var index = 0
            while (cursor.moveToNext()) {
                val currentNotebook = cursor.getString(1)
                if (currentNotebook != notebookId) { notebookId = currentNotebook; index = 0 }
                index++
                val pageId = cursor.getString(0)
                pagePositions[pageId] = index
                firstPageByNotebook.putIfAbsent(currentNotebook, pageId to index)
            }
        }
        titleMatches.forEach { match ->
            currentCoroutineContext().ensureActive()
            val page = firstPageByNotebook[match.document.notebookId] ?: return@forEach
            addMatch(SearchHit(page.first, match.document.notebookId, match.document.title, page.second, match.snippet, match.source))
        }

        data class RecognitionCursor(val notebookUpdatedAt: Long, val rowUpdatedAt: Long, val id: String)
        var recognitionCursor: RecognitionCursor? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val cursor = recognitionCursor
            val predicate = if (cursor == null) "" else
                " and (n.updated_at < ? or (n.updated_at = ? and (r.updated_at < ? or (r.updated_at = ? and r.id < ?))))"
            val args = if (cursor == null) emptyArray() else arrayOf(
                cursor.notebookUpdatedAt.toString(), cursor.notebookUpdatedAt.toString(),
                cursor.rowUpdatedAt.toString(), cursor.rowUpdatedAt.toString(), cursor.id,
            )
            var rows = 0
            var last: RecognitionCursor? = null
            database.rawQuery(
                """select r.page_id, p.notebook_id, n.title, r.text, r.source,
                          n.updated_at, r.updated_at, r.id
                   from recognition r join pages p on p.id = r.page_id join notebooks n on n.id = p.notebook_id
                   where p.deleted_at is null and n.deleted_at is null$predicate
                     and (r.source <> 'ocr' or (r.source_sha is not null and r.pdf_page_index is not null
                         and exists (select 1 from assets a where a.id = p.asset_id and a.sha256 = r.source_sha
                             and p.pdf_page_index = r.pdf_page_index)))
                   order by n.updated_at desc, r.updated_at desc, r.id desc limit ${SEARCH_PAGE_SIZE}""",
                args,
            ).use { c ->
                while (c.moveToNext()) {
                    rows++
                    currentCoroutineContext().ensureActive()
                    val text = c.getString(3)
                    val snippet = snippet(text)
                    if (snippet.isNotEmpty()) addMatch(SearchHit(c.getString(0), c.getString(1), c.getString(2), pagePositions[c.getString(0)] ?: 1, snippet, c.getString(4)))
                    last = RecognitionCursor(c.getLong(5), c.getLong(6), c.getString(7))
                }
            }
            if (rows < SEARCH_PAGE_SIZE) break
            recognitionCursor = last ?: break
        }

        data class MarkCursor(val rowUpdatedAt: Long, val id: String)
        var markCursor: MarkCursor? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val cursor = markCursor
            val predicate = if (cursor == null) "" else " and (m.updated_at < ? or (m.updated_at = ? and m.id < ?))"
            val args = if (cursor == null) emptyArray() else arrayOf(
                cursor.rowUpdatedAt.toString(), cursor.rowUpdatedAt.toString(), cursor.id,
            )
            var rows = 0
            var last: MarkCursor? = null
            database.rawQuery(
                """select m.page_id, p.notebook_id, n.title, m.text, m.note,
                          m.updated_at, m.id
                   from pdf_marks m join pages p on p.id = m.page_id join notebooks n on n.id = p.notebook_id
                   where m.deleted = 0 and p.deleted_at is null and n.deleted_at is null$predicate
                   order by m.updated_at desc, m.id desc limit ${SEARCH_PAGE_SIZE}""",
                args,
            ).use { c ->
                while (c.moveToNext()) {
                    rows++
                    currentCoroutineContext().ensureActive()
                    val content = listOf(c.getString(3), c.getString(4).orEmpty()).filter(String::isNotBlank).joinToString(" ")
                    val snippet = snippet(content)
                    if (snippet.isNotEmpty()) addMatch(SearchHit(c.getString(0), c.getString(1), c.getString(2), pagePositions[c.getString(0)] ?: 1, snippet, "pdf_mark"))
                    last = MarkCursor(c.getLong(5), c.getString(6))
                }
            }
            if (rows < SEARCH_PAGE_SIZE) break
            markCursor = last ?: break
        }
        SearchResults(buckets.getValue(SearchFilter.All), counts.getValue(SearchFilter.All), buckets, counts)
    }

    suspend fun renameNotebook(id: String, title: String) = withContext(Dispatchers.IO) {
        helper.writableDatabase.update("notebooks", ContentValues().apply { put("title", title); put("updated_at", System.currentTimeMillis()) }, "id = ?", arrayOf(id))
        mark("notebooks", id); notifyChanged()
    }

    suspend fun deleteNotebook(id: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        helper.writableDatabase.update("notebooks", ContentValues().apply { put("deleted_at", now); put("updated_at", now) }, "id = ?", arrayOf(id))
        mark("notebooks", id); notifyChanged()
    }

    suspend fun deletePage(pageId: String) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val notebookId = db.rawQuery(
                "select notebook_id from pages where id = ? and deleted_at is null",
                arrayOf(pageId),
            ).use { if (it.moveToFirst()) it.getString(0) else null }
            val parentId = notebookId ?: return@withContext

            db.update("pages", ContentValues().apply { put("deleted_at", now); put("updated_at", now) }, "id = ?", arrayOf(pageId))
            mark("pages", pageId)

            val pdfMarkIds = db.rawQuery(
                "select id from pdf_marks where page_id = ? and deleted = 0",
                arrayOf(pageId),
            ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            db.update(
                "pdf_marks",
                ContentValues().apply { put("deleted", 1); put("updated_at", now) },
                "page_id = ? and deleted = 0",
                arrayOf(pageId),
            )
            pdfMarkIds.forEach { mark("pdf_marks", it) }

            val textBlockIds = db.rawQuery(
                "select id from text_blocks where page_id = ? and deleted_at is null",
                arrayOf(pageId),
            ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            db.update("text_blocks", ContentValues().apply { put("deleted_at", now); put("updated_at", now) }, "page_id = ? and deleted_at is null", arrayOf(pageId))
            textBlockIds.forEach { mark("text_blocks", it) }

            // Keep the original row identity and bytes after removing active page content. The
            // tombstone is local-only until the versioned RPC acknowledges that exact stroke id.
            db.query(
                "stroke_batches",
                arrayOf("id", "page_id", "layer", "revision", "stroke_count", "data"),
                "page_id = ?", arrayOf(pageId), null, null, "layer asc",
            ).use { strokes ->
                while (strokes.moveToNext()) {
                    db.insertWithOnConflict("stroke_delete_tombstones", null, ContentValues().apply {
                        put("id", strokes.getString(0)); put("page_id", strokes.getString(1)); put("layer", strokes.getInt(2))
                        put("revision", strokes.getInt(3)); put("stroke_count", strokes.getInt(4)); put("data", strokes.getBlob(5))
                        put("deleted_at", now); put("updated_at", now)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            db.delete("stroke_batches", "page_id = ?", arrayOf(pageId))
            mark("stroke_batches", pageId)
            db.delete("recognition", "page_id = ?", arrayOf(pageId))
            mark("recognition", pageId)
            val imageIds = db.rawQuery(
                "select id from page_images where page_id = ? and deleted_at is null",
                arrayOf(pageId),
            ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
            db.update(
                "page_images",
                ContentValues().apply { put("deleted_at", now); put("updated_at", now) },
                "page_id = ? and deleted_at is null",
                arrayOf(pageId),
            )
            imageIds.forEach { mark("page_images", it) }

            touchNotebook(parentId, now)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
    }

    suspend fun duplicatePage(pageId: String): String = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        val newId = UUID.randomUUID().toString()
        val manualCopyPlans = mutableListOf<ManualRepairCopyPlan>()
        var transactionCommitted = false
        try {
            stageManualRepairCopy(pageId, newId)?.let { manualCopyPlans += it }
            publishManualRepairCopies(manualCopyPlans)
            db.beginTransaction()
            try {
                manualCopyPlans.firstOrNull()?.let { verifyManualRepairCopy(db, pageId, it) }
            val pages = loadPagesForPage(pageId)
            val sourceIndex = pages.indexOfFirst { it.id == pageId }
            require(sourceIndex >= 0) { "Page does not exist" }
            val source = pages[sourceIndex]
            val insertPlan = PageSortKeyPlanner.insertAfter(pages.map { it.sortKey }, sourceIndex)
            insertPlan.renumberedKeys?.let { keys -> rekeyPages(pages, keys, now) }

            db.insertOrThrow("pages", null, ContentValues().apply {
                put("id", newId); put("notebook_id", source.notebookId); put("sort_key", insertPlan.sortKey)
                put("kind", source.kind.db); put("asset_id", source.assetId); put("pdf_page_index", source.pdfPageIndex)
                put("width_pt", source.widthPt); put("height_pt", source.heightPt); put("bookmarked", if (source.bookmarked) 1 else 0)
                put("rotation", source.rotation)
                put("created_at", now); put("updated_at", now)
            })
            mark("pages", newId)

            db.rawQuery(
                "select kind, color_argb, quads, char_start, char_end, text, note, created_at from pdf_marks where page_id = ? and deleted = 0",
                arrayOf(pageId),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = UUID.randomUUID().toString()
                    db.insertOrThrow("pdf_marks", null, ContentValues().apply {
                        put("id", id)
                        put("notebook_id", source.notebookId)
                        put("page_id", newId)
                        put("kind", cursor.getString(0))
                        put("color_argb", cursor.getInt(1))
                        put("quads", cursor.getString(2))
                        if (cursor.isNull(3)) putNull("char_start") else put("char_start", cursor.getInt(3))
                        if (cursor.isNull(4)) putNull("char_end") else put("char_end", cursor.getInt(4))
                        put("text", cursor.getString(5))
                        if (cursor.isNull(6)) putNull("note") else put("note", cursor.getString(6))
                        put("created_at", cursor.getLong(7))
                        put("updated_at", now)
                        put("deleted", 0)
                    })
                    mark("pdf_marks", id)
                }
            }

            val batches = db.rawQuery(
                "select layer, revision, stroke_count, data from stroke_batches where page_id = ?",
                arrayOf(pageId),
            ).use { c ->
                buildList {
                    while (c.moveToNext()) add(StoredStrokeBatch(c.getInt(0), c.getInt(1), c.getInt(2), c.getBlob(3)))
                }
            }
            batches.forEach { batch ->
                db.insertOrThrow("stroke_batches", null, ContentValues().apply {
                    put("id", UUID.randomUUID().toString()); put("page_id", newId)
                    put("layer", batch.layer); put("revision", batch.revision); put("stroke_count", batch.strokeCount)
                    put("data", batch.data); put("updated_at", now)
                })
            }
            if (batches.isNotEmpty()) mark("stroke_batches", newId)

            val blocks = db.rawQuery(
                "select x_pt, y_pt, w_pt, direction, content, font_size_pt, color_argb, rotation_degrees from text_blocks where page_id = ? and deleted_at is null",
                arrayOf(pageId),
            ).use { c ->
                buildList {
                    while (c.moveToNext()) add(
                        StoredTextBlock(
                            x = c.getFloat(0),
                            y = c.getFloat(1),
                            width = c.getFloat(2),
                            direction = c.getString(3),
                            content = c.getString(4),
                            fontSizePt = c.getFloat(5),
                            colorArgb = if (c.isNull(6)) null else c.getInt(6),
                            rotationDegrees = c.getFloat(7),
                        ),
                    )
                }
            }
            blocks.forEach { block ->
                val id = UUID.randomUUID().toString()
                db.insertOrThrow("text_blocks", null, ContentValues().apply {
                    put("id", id); put("page_id", newId); put("x_pt", block.x); put("y_pt", block.y)
                    put("w_pt", block.width); put("direction", block.direction); put("content", block.content)
                    put("font_size_pt", block.fontSizePt)
                    if (block.colorArgb == null) putNull("color_argb") else put("color_argb", block.colorArgb)
                    put("rotation_degrees", block.rotationDegrees)
                    put("updated_at", now)
                })
                mark("text_blocks", id)
            }

            val images = db.rawQuery(
                "select asset_id, x_pt, y_pt, w_pt, h_pt from page_images where page_id = ? and deleted_at is null",
                arrayOf(pageId),
            ).use { c ->
                buildList {
                    while (c.moveToNext()) add(
                        listOf(c.getString(0), c.getFloat(1), c.getFloat(2), c.getFloat(3), c.getFloat(4))
                    )
                }
            }
            images.forEach { image ->
                val imageId = UUID.randomUUID().toString()
                db.insertOrThrow("page_images", null, ContentValues().apply {
                    put("id", imageId); put("page_id", newId); put("asset_id", image[0] as String)
                    put("x_pt", image[1] as Float); put("y_pt", image[2] as Float)
                    put("w_pt", image[3] as Float); put("h_pt", image[4] as Float); put("updated_at", now)
                })
                mark("page_images", imageId)
            }

            val sourceAuthority = currentPdfSource(db, pageId)
            val (ocrWhere, ocrArgs) = if (sourceAuthority != null) {
                "page_id = ? and source_sha = ? and pdf_page_index = ?" to arrayOf(pageId, sourceAuthority.first, sourceAuthority.second.toString())
            } else {
                "page_id = ? and source_sha is null and pdf_page_index is null" to arrayOf(pageId)
            }
            db.rawQuery(
                "select word_index, text, left_pt, top_pt, right_pt, bottom_pt, confidence, source_sha, pdf_page_index from ocr_words where $ocrWhere order by word_index",
                ocrArgs,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val word = StoredOcrWord(
                        index = cursor.getInt(0),
                        text = cursor.getString(1),
                        left = cursor.getFloat(2),
                        top = cursor.getFloat(3),
                        right = cursor.getFloat(4),
                        bottom = cursor.getFloat(5),
                        confidence = cursor.getFloat(6),
                        sourceSha = cursor.getStringOrNull(7),
                        pdfPageIndex = if (cursor.isNull(8)) null else cursor.getInt(8),
                    )
                    db.insertOrThrow("ocr_words", null, ContentValues().apply {
                        put("page_id", newId)
                        put("word_index", word.index)
                        put("text", word.text)
                        put("left_pt", word.left)
                        put("top_pt", word.top)
                        put("right_pt", word.right)
                        put("bottom_pt", word.bottom)
                        put("confidence", word.confidence)
                        if (word.sourceSha == null) putNull("source_sha") else put("source_sha", word.sourceSha)
                        if (word.pdfPageIndex == null) putNull("pdf_page_index") else put("pdf_page_index", word.pdfPageIndex)
                    })
                }
            }

            val recognitionWhere = if (sourceAuthority != null) {
                "page_id = ? and source <> 'text' and (source <> 'ocr' or (source_sha = ? and pdf_page_index = ?))"
            } else {
                "page_id = ? and source <> 'text' and (source <> 'ocr' or (source_sha is null and pdf_page_index is null))"
            }
            val recognitionArgs = if (sourceAuthority != null) {
                arrayOf(pageId, sourceAuthority.first, sourceAuthority.second.toString())
            } else {
                arrayOf(pageId)
            }
            db.rawQuery(
                "select source, language, text, source_sha, pdf_page_index from recognition where $recognitionWhere",
                recognitionArgs,
            ).use { c ->
                while (c.moveToNext()) {
                    db.insertOrThrow("recognition", null, ContentValues().apply {
                        put("id", UUID.randomUUID().toString()); put("page_id", newId); put("source", c.getString(0))
                        put("language", c.getStringOrNull(1)); put("text", c.getString(2)); put("updated_at", now)
                        if (c.isNull(3)) putNull("source_sha") else put("source_sha", c.getString(3))
                        if (c.isNull(4)) putNull("pdf_page_index") else put("pdf_page_index", c.getInt(4))
                    })
                }
            }
            indexTextBlocks(newId)
            manualCopyPlans.firstOrNull()?.let { verifyManualRepairDestination(db, it) }
            // recognition is page-scoped in SyncEngine; queue the complete derived set after
            // copying source-owned OCR/ink rows and rebuilding the duplicate's typed-text index.
            mark("recognition", newId)
            touchNotebook(source.notebookId, now)
            db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            transactionCommitted = true
            finalizeManualRepairCopies(manualCopyPlans)
        } catch (error: Throwable) {
            if (!transactionCommitted) discardManualRepairCopies(manualCopyPlans)
            throw error
        }
        notifyChanged()
        newId
    }

    suspend fun extractPageRange(notebookId: String, firstPage: Int, lastPage: Int, title: String): String =
        withContext(Dispatchers.IO) {
            val sourcePages = pages(notebookId).first()
            require(firstPage in 1..sourcePages.size && lastPage in firstPage..sourcePages.size) {
                "Choose a valid page range"
            }
            val sourceNotebook = notebooks().first().firstOrNull { it.id == notebookId }
                ?: error("Notebook not found")
            val selected = sourcePages.subList(firstPage - 1, lastPage)
            val db = helper.writableDatabase
            val now = System.currentTimeMillis()
            val newNotebookId = UUID.randomUUID().toString()
            val plannedPageIds = selected.map { UUID.randomUUID().toString() }
            val manualCopyPlans = mutableListOf<ManualRepairCopyPlan>()
            var transactionCommitted = false
            try {
                selected.forEachIndexed { index, page ->
                    stageManualRepairCopy(page.id, plannedPageIds[index])?.let { manualCopyPlans += it }
                }
                publishManualRepairCopies(manualCopyPlans)
                db.beginTransaction()
                try {
                db.insertOrThrow("notebooks", null, ContentValues().apply {
                    put("id", newNotebookId)
                    put("title", title.trim().ifBlank { "${sourceNotebook.title} (pages $firstPage-$lastPage)" })
                    put("folder_id", sourceNotebook.folderId)
                    put("document_kind", if (selected.all { it.kind == PageKind.PDF }) "pdf" else "notes")
                    put("cover_color", sourceNotebook.coverColor)
                    put("language", sourceNotebook.language)
                    put("sort_order", 0)
                    put("created_at", now)
                    put("updated_at", now)
                })
                markInTransaction(db, "notebooks", newNotebookId)
                selected.forEachIndexed { index, page ->
                    val newPageId = plannedPageIds[index]
                    manualCopyPlans.firstOrNull { it.copy.sourcePageId == page.id }?.let {
                        verifyManualRepairCopy(db, page.id, it)
                    }
                    db.insertOrThrow("pages", null, ContentValues().apply {
                        put("id", newPageId)
                        put("notebook_id", newNotebookId)
                        put("sort_key", index + 1.0)
                        put("kind", page.kind.db)
                        put("asset_id", page.assetId)
                        put("pdf_page_index", page.pdfPageIndex)
                        put("width_pt", page.widthPt)
                        put("height_pt", page.heightPt)
                        put("rotation", page.rotation)
                        put("bookmarked", if (page.bookmarked) 1 else 0)
                        put("created_at", now)
                        put("updated_at", now)
                    })
                    markInTransaction(db, "pages", newPageId)

                    db.rawQuery(
                        "select layer, revision, stroke_count, data from stroke_batches where page_id = ?",
                        arrayOf(page.id),
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            db.insertOrThrow("stroke_batches", null, ContentValues().apply {
                                put("id", UUID.randomUUID().toString())
                                put("page_id", newPageId)
                                put("layer", cursor.getInt(0))
                                put("revision", cursor.getInt(1))
                                put("stroke_count", cursor.getInt(2))
                                put("data", cursor.getBlob(3))
                                put("updated_at", now)
                            })
                            markInTransaction(db, "stroke_batches", newPageId)
                        }
                    }
                    db.rawQuery(
                        "select x_pt, y_pt, w_pt, direction, content, font_size_pt, color_argb, rotation_degrees from text_blocks where page_id = ? and deleted_at is null",
                        arrayOf(page.id),
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val id = UUID.randomUUID().toString()
                            db.insertOrThrow("text_blocks", null, ContentValues().apply {
                                put("id", id)
                                put("page_id", newPageId)
                                put("x_pt", cursor.getFloat(0))
                                put("y_pt", cursor.getFloat(1))
                                put("w_pt", cursor.getFloat(2))
                                put("direction", cursor.getString(3))
                                put("content", cursor.getString(4))
                                put("font_size_pt", cursor.getFloat(5))
                                if (cursor.isNull(6)) putNull("color_argb") else put("color_argb", cursor.getInt(6))
                                put("rotation_degrees", cursor.getFloat(7))
                                put("updated_at", now)
                            })
                            markInTransaction(db, "text_blocks", id)
                        }
                    }
                    db.rawQuery(
                        "select asset_id, x_pt, y_pt, w_pt, h_pt from page_images where page_id = ? and deleted_at is null",
                        arrayOf(page.id),
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val id = UUID.randomUUID().toString()
                            db.insertOrThrow("page_images", null, ContentValues().apply {
                                put("id", id)
                                put("page_id", newPageId)
                                put("asset_id", cursor.getString(0))
                                put("x_pt", cursor.getFloat(1))
                                put("y_pt", cursor.getFloat(2))
                                put("w_pt", cursor.getFloat(3))
                                put("h_pt", cursor.getFloat(4))
                                put("updated_at", now)
                            })
                            markInTransaction(db, "page_images", id)
                        }
                    }
                    db.rawQuery(
                        "select kind, color_argb, quads, char_start, char_end, text, note, created_at from pdf_marks where page_id = ? and deleted = 0",
                        arrayOf(page.id),
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            val id = UUID.randomUUID().toString()
                            db.insertOrThrow("pdf_marks", null, ContentValues().apply {
                                put("id", id)
                                put("notebook_id", newNotebookId)
                                put("page_id", newPageId)
                                put("kind", cursor.getString(0))
                                put("color_argb", cursor.getInt(1))
                                put("quads", cursor.getString(2))
                                if (cursor.isNull(3)) putNull("char_start") else put("char_start", cursor.getInt(3))
                                if (cursor.isNull(4)) putNull("char_end") else put("char_end", cursor.getInt(4))
                                put("text", cursor.getString(5))
                                put("note", cursor.getString(6))
                                put("created_at", cursor.getLong(7))
                                put("updated_at", now)
                                put("deleted", 0)
                            })
                            markInTransaction(db, "pdf_marks", id)
                        }
                    }
                    val sourceAuthority = currentPdfSource(db, page.id)
                    val recognitionWhere = if (sourceAuthority != null) {
                        "page_id = ? and source <> 'text' and (source <> 'ocr' or (source_sha = ? and pdf_page_index = ?))"
                    } else {
                        "page_id = ? and source <> 'text' and (source <> 'ocr' or (source_sha is null and pdf_page_index is null))"
                    }
                    val recognitionArgs = if (sourceAuthority != null) {
                        arrayOf(page.id, sourceAuthority.first, sourceAuthority.second.toString())
                    } else {
                        arrayOf(page.id)
                    }
                    db.rawQuery(
                        "select source, language, text, source_sha, pdf_page_index from recognition where $recognitionWhere",
                        recognitionArgs,
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            db.insertOrThrow("recognition", null, ContentValues().apply {
                                put("id", UUID.randomUUID().toString())
                                put("page_id", newPageId)
                                put("source", cursor.getString(0))
                                if (cursor.isNull(1)) putNull("language") else put("language", cursor.getString(1))
                                put("text", cursor.getString(2))
                                put("updated_at", now)
                                if (cursor.isNull(3)) putNull("source_sha") else put("source_sha", cursor.getString(3))
                                if (cursor.isNull(4)) putNull("pdf_page_index") else put("pdf_page_index", cursor.getInt(4))
                            })
                        }
                    }
                    db.rawQuery(
                        "select 1 from recognition where page_id = ? and source = 'ocr' limit 1",
                        arrayOf(newPageId),
                    ).use { ocrRecognition ->
                        if (ocrRecognition.moveToFirst()) {
                            val (ocrWhere, ocrArgs) = if (sourceAuthority != null) {
                                "page_id = ? and source_sha = ? and pdf_page_index = ?" to arrayOf(page.id, sourceAuthority.first, sourceAuthority.second.toString())
                            } else {
                                "page_id = ? and source_sha is null and pdf_page_index is null" to arrayOf(page.id)
                            }
                            db.rawQuery(
                                "select word_index, text, left_pt, top_pt, right_pt, bottom_pt, confidence, source_sha, pdf_page_index from ocr_words where $ocrWhere order by word_index",
                                ocrArgs,
                            ).use { cursor ->
                                while (cursor.moveToNext()) {
                                    db.insertOrThrow("ocr_words", null, ContentValues().apply {
                                        put("page_id", newPageId)
                                        put("word_index", cursor.getInt(0))
                                        put("text", cursor.getString(1))
                                        put("left_pt", cursor.getFloat(2))
                                        put("top_pt", cursor.getFloat(3))
                                        put("right_pt", cursor.getFloat(4))
                                        put("bottom_pt", cursor.getFloat(5))
                                        put("confidence", cursor.getFloat(6))
                                        if (cursor.isNull(7)) putNull("source_sha") else put("source_sha", cursor.getString(7))
                                        if (cursor.isNull(8)) putNull("pdf_page_index") else put("pdf_page_index", cursor.getInt(8))
                                    })
                                }
                            }
                        }
                    }
                    indexTextBlocks(newPageId, db, outboxInTransaction = true)
                    manualCopyPlans.firstOrNull { it.copy.destinationPageId == newPageId }?.let {
                        verifyManualRepairDestination(db, it)
                    }
                }
                db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                transactionCommitted = true
                finalizeManualRepairCopies(manualCopyPlans)
            } catch (error: Throwable) {
                if (!transactionCommitted) discardManualRepairCopies(manualCopyPlans)
                throw error
            }
            runCatching { onLocalChange?.invoke() }
            notifyChanged()
            newNotebookId
        }

    suspend fun movePage(pageId: String, toIndex: Int) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        var changed = false
        db.beginTransaction()
        try {
            val pages = loadPagesForPage(pageId)
            val fromIndex = pages.indexOfFirst { it.id == pageId }
            if (fromIndex < 0) return@withContext
            val plan = PageSortKeyPlanner.move(pages.map { it.sortKey }, fromIndex, toIndex.coerceIn(0, pages.lastIndex))
            if (plan.order.indices.all { pages[plan.order[it]].sortKey == plan.sortKeys[it] }) return@withContext

            if (plan.renumbered) {
                plan.order.forEachIndexed { index, originalIndex ->
                    updatePageSortKey(pages[originalIndex], plan.sortKeys[index], now)
                }
            } else {
                val position = plan.order.indexOf(fromIndex)
                updatePageSortKey(pages[fromIndex], plan.sortKeys[position], now)
            }
            touchNotebook(pages[fromIndex].notebookId, now)
            db.setTransactionSuccessful()
            changed = true
        } finally {
            db.endTransaction()
        }
        if (changed) notifyChanged()
    }

    suspend fun setPageKind(pageId: String, kind: PageKind) = withContext(Dispatchers.IO) {
        require(kind != PageKind.PDF) { "PDF pages can only be created by importing a PDF" }
        val db = helper.writableDatabase
        val page = db.rawQuery(
            "select notebook_id, kind from pages where id = ? and deleted_at is null",
            arrayOf(pageId),
        ).use { c ->
            if (c.moveToFirst()) c.getString(0) to PageKind.from(c.getString(1)) else null
        } ?: throw IllegalArgumentException("Page does not exist")
        check(page.second != PageKind.PDF) { "PDF pages cannot change templates" }
        if (page.second == kind) return@withContext

        val now = System.currentTimeMillis()
        db.update("pages", ContentValues().apply { put("kind", kind.db); put("updated_at", now) }, "id = ?", arrayOf(pageId))
        mark("pages", pageId)
        touchNotebook(page.first, now)
        notifyChanged()
    }

    suspend fun addPage(notebookId: String, kind: PageKind, afterSortKey: Double? = null, widthPt: Float = 595f, heightPt: Float = 842f,
                        assetId: String? = null, pdfPageIndex: Int? = null): String = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val pages = loadPages(notebookId)
            val afterIndex = afterSortKey?.let { sortKey -> pages.indexOfLast { it.sortKey == sortKey } } ?: pages.lastIndex
            val insertPlan = PageSortKeyPlanner.insertAfter(pages.map { it.sortKey }, afterIndex)
            insertPlan.renumberedKeys?.let { keys -> rekeyPages(pages, keys, now) }
            db.insertOrThrow("pages", null, ContentValues().apply {
                put("id", id); put("notebook_id", notebookId); put("sort_key", insertPlan.sortKey); put("kind", kind.db)
                put("asset_id", assetId); put("pdf_page_index", pdfPageIndex); put("width_pt", widthPt); put("height_pt", heightPt)
                put("created_at", now); put("updated_at", now)
            })
            touchNotebook(notebookId, now)
            mark("pages", id)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyChanged()
        id
    }

    /** Imports a PDF as one page per PDF page. */
    suspend fun addPdfPages(notebookId: String, asset: Asset, pageSizesPt: List<Pair<Float, Float>>) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.insertWithOnConflict("assets", null, ContentValues().apply {
                put("id", asset.id); put("kind", asset.kind); put("local_path", asset.localPath); put("byte_size", asset.byteSize)
                put("sha256", asset.sha256); put("page_count", asset.pageCount); put("name", asset.name); put("created_at", now)
            }, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
            mark("assets", asset.id)
            var sortKey = maxSortKey(notebookId)
            pageSizesPt.forEachIndexed { index, (w, h) ->
                sortKey += 1.0
                val pageId = UUID.randomUUID().toString()
                mark("pages", pageId)
                db.insertOrThrow("pages", null, ContentValues().apply {
                    put("id", pageId); put("notebook_id", notebookId); put("sort_key", sortKey); put("kind", PageKind.PDF.db)
                    put("asset_id", asset.id); put("pdf_page_index", index); put("width_pt", w); put("height_pt", h)
                    put("created_at", now); put("updated_at", now)
                })
            }
            touchNotebook(notebookId, now)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        notifyChanged()
    }

    fun observeAsset(id: String): Flow<Asset?> = observeSnapshot { asset(id) }

    suspend fun asset(id: String): Asset? = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery("select id, kind, local_path, byte_size, sha256, page_count, name from assets where id = ?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) null else Asset(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getString(4), if (c.isNull(5)) null else c.getInt(5), c.getStringOrNull(6))
        }
    }

    suspend fun addPageImage(pageId: String, asset: Asset, xPt: Float, yPt: Float, wPt: Float, hPt: Float): PageImage =
        withContext(Dispatchers.IO) {
            val db = helper.writableDatabase
            val now = System.currentTimeMillis()
            val imageId = UUID.randomUUID().toString()
            val notebookId = db.rawQuery(
                "select notebook_id from pages where id = ? and deleted_at is null",
                arrayOf(pageId),
            ).use { if (it.moveToFirst()) it.getString(0) else throw IllegalArgumentException("Page does not exist") }
            db.beginTransaction()
            try {
                db.insertWithOnConflict("assets", null, ContentValues().apply {
                    put("id", asset.id); put("kind", asset.kind); put("local_path", asset.localPath)
                    put("byte_size", asset.byteSize); put("sha256", asset.sha256); putNull("page_count")
                    put("name", asset.name); put("created_at", now)
                }, SQLiteDatabase.CONFLICT_IGNORE)
                mark("assets", asset.id)
                db.insertOrThrow("page_images", null, ContentValues().apply {
                    put("id", imageId); put("page_id", pageId); put("asset_id", asset.id)
                    put("x_pt", xPt); put("y_pt", yPt); put("w_pt", wPt); put("h_pt", hPt); put("updated_at", now)
                })
                mark("page_images", imageId)
                db.update("pages", ContentValues().apply { put("updated_at", now) }, "id = ?", arrayOf(pageId))
                touchNotebook(notebookId, now)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            notifyChanged()
            PageImage(imageId, pageId, asset.id, xPt, yPt, wPt, hPt, now, asset.localPath)
        }

    suspend fun savePageImages(pageId: String, images: List<PageImage>, generation: Long? = null): SaveWriteResult = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        val notebookId = db.rawQuery(
            "select notebook_id from pages where id = ? and deleted_at is null",
            arrayOf(pageId),
        ).use { if (it.moveToFirst()) it.getString(0) else return@withContext SaveWriteResult(pageId, generation ?: 0L, applied = false) }
        val saveGeneration = saveStates.begin(pageId, generation)
        val saved = images.filter { it.pageId == pageId }
        val savedIds = saved.mapTo(HashSet()) { it.id }
        try {
            val applied = saveStates.withSerializedWrite(pageId, generation) {
                db.beginTransaction()
                try {
                    db.rawQuery("select id from page_images where page_id = ? and deleted_at is null", arrayOf(pageId)).use { c ->
                        val removed = buildList { while (c.moveToNext()) if (c.getString(0) !in savedIds) add(c.getString(0)) }
                        removed.forEach { id ->
                            db.update("page_images", ContentValues().apply { put("deleted_at", now); put("updated_at", now) }, "id = ?", arrayOf(id))
                            markInTransaction(db, "page_images", id)
                        }
                    }
                    saved.forEach { image ->
                        db.insertWithOnConflict("page_images", null, ContentValues().apply {
                            put("id", image.id); put("page_id", pageId); put("asset_id", image.assetId)
                            put("x_pt", image.xPt); put("y_pt", image.yPt); put("w_pt", image.wPt); put("h_pt", image.hPt)
                            put("updated_at", now); putNull("deleted_at")
                        }, SQLiteDatabase.CONFLICT_REPLACE)
                        markInTransaction(db, "page_images", image.id)
                    }
                    require(db.update("pages", ContentValues().apply { put("updated_at", now) }, "id = ?", arrayOf(pageId)) == 1) {
                        "Page disappeared while saving images"
                    }
                    touchNotebook(notebookId, now)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            if (applied == null) return@withContext SaveWriteResult(pageId, saveGeneration, applied = false)
        } catch (failure: Throwable) {
            saveStates.failure(pageId, saveGeneration, failure)
            throw failure
        }
        saveStates.success(pageId, saveGeneration)
        runCatching { onLocalChange?.invoke() }
        notifyChanged()
        SaveWriteResult(pageId, saveGeneration)
    }

    suspend fun loadStrokes(pageId: String, layer: Int = 0): ByteArray? = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery("select data from stroke_batches where page_id = ? and layer = ?", arrayOf(pageId, layer.toString())).use { c ->
            if (c.moveToFirst()) c.getBlob(0) else null
        }
    }

    /**
     * Updates an existing batch in place so its id and child/history relationships survive. The
     * caller holds the per-page save lock and an open transaction, so the existence check and the
     * insert cannot be interleaved with another stroke writer.
     */
    private fun saveStrokesSQL(
        db: SQLiteDatabase,
        pageId: String,
        data: ByteArray,
        strokeCount: Int,
        layer: Int,
        now: Long,
    ): Int {
        val current = db.rawQuery(
            "select id, revision from stroke_batches where page_id = ? and layer = ?",
            arrayOf(pageId, layer.toString()),
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) to cursor.getInt(1) else null
        }
        if (current != null) {
            val nextRevision = current.second + 1
            check(db.update("stroke_batches", ContentValues().apply {
                put("revision", nextRevision)
                put("stroke_count", strokeCount)
                put("data", data)
                put("updated_at", now)
            }, "id = ?", arrayOf(current.first)) == 1) {
                "Stroke batch disappeared while updating"
            }
            return nextRevision
        }
        db.insertOrThrow("stroke_batches", null, ContentValues().apply {
            put("id", UUID.randomUUID().toString())
            put("page_id", pageId)
            put("layer", layer)
            put("revision", 1)
            put("stroke_count", strokeCount)
            put("data", data)
            put("updated_at", now)
        })
        return 1
    }

    suspend fun saveStrokes(
        pageId: String,
        data: ByteArray,
        strokeCount: Int,
        layer: Int = 0,
        generation: Long? = null,
    ): SaveWriteResult = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        val saveGeneration = saveStates.begin(pageId, generation)
        var revision = 0
        try {
            val applied = saveStates.withSerializedWrite(pageId, generation) {
                db.beginTransaction()
                try {
                    revision = saveStrokesSQL(db, pageId, data, strokeCount, layer, now)
                    require(db.update("pages", ContentValues().apply { put("updated_at", now) }, "id = ?", arrayOf(pageId)) == 1) {
                        "Page disappeared while saving strokes"
                    }
                    markInTransaction(db, "stroke_batches", pageId)
                    markInTransaction(db, "pages", pageId)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            if (applied == null) return@withContext SaveWriteResult(pageId, saveGeneration, applied = false)
        } catch (failure: Throwable) {
            saveStates.failure(pageId, saveGeneration, failure)
            throw failure
        }
        saveStates.success(pageId, saveGeneration)
        runCatching { onLocalChange?.invoke() }
        notifyChanged()
        SaveWriteResult(pageId, saveGeneration, revision)
    }

    fun audioRecordings(notebookId: String): Flow<List<AudioRecording>> = observeSnapshot { loadAudioRecordings(notebookId) }

    private fun loadAudioRecordings(notebookId: String): List<AudioRecording> =
        helper.readableDatabase.rawQuery(
            """select id, notebook_id, title, started_at, duration_ms, segments, deleted, active
               from recordings where notebook_id = ? and deleted = 0 order by started_at desc""",
            arrayOf(notebookId),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    AudioRecording(
                        id = cursor.getString(0),
                        notebookId = cursor.getString(1),
                        title = cursor.getString(2),
                        startedAt = cursor.getLong(3),
                        durationMs = cursor.getLong(4),
                        segments = JSONArray(cursor.getString(5)).let { json ->
                            List(json.length()) { index -> json.getString(index) }
                        },
                        deleted = cursor.getInt(6) != 0,
                        active = cursor.getInt(7) != 0,
                    ),
                )
            }
        }

    suspend fun createAudioRecording(
        id: String,
        notebookId: String,
        title: String,
        startedAt: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        var inserted = false
        db.beginTransaction()
        try {
            val active = db.rawQuery(
                "select id, notebook_id from recordings where active = 1 and deleted = 0 order by started_at, id",
                null,
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1))
                }
            }
            when {
                active.size == 1 && active.single() == (id to notebookId) -> Unit
                active.isNotEmpty() -> throw IllegalStateException(
                    "Another notebook already owns the active audio recording session.",
                )
                else -> {
                    db.insertOrThrow("recordings", null, ContentValues().apply {
                        put("id", id)
                        put("notebook_id", notebookId)
                        put("title", title)
                        put("started_at", startedAt)
                        put("updated_at", startedAt)
                        put("segments", "[]")
                        put("active", 1)
                    })
                    markInTransaction(db, "recordings", id)
                    inserted = true
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (inserted) notifyChanged()
    }

    suspend fun activeAudioRecordingId(notebookId: String): String? = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery(
            "select id from recordings where notebook_id = ? and active = 1 and deleted = 0 order by started_at desc limit 1",
            arrayOf(notebookId),
        ).use { if (it.moveToFirst()) it.getString(0) else null }
    }

    suspend fun activeAudioRecording(notebookId: String): AudioRecording? = withContext(Dispatchers.IO) {
        loadAudioRecordings(notebookId).firstOrNull(AudioRecording::active)
    }

    suspend fun activeAudioRecordings(): List<AudioRecording> = withContext(Dispatchers.IO) {
        val notebookIds = helper.readableDatabase.rawQuery(
            "select distinct notebook_id from recordings where active = 1 and deleted = 0",
            null,
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        notebookIds.flatMap(::loadAudioRecordings).filter(AudioRecording::active)
    }

    suspend fun appendAudioSegment(recordingId: String, segmentPath: String, durationMs: Long) =
        withContext(Dispatchers.IO) {
            val db = helper.writableDatabase
            var changed = false
            db.beginTransaction()
            try {
                val current = db.rawQuery(
                    "select segments, duration_ms from recordings where id = ? and deleted = 0",
                    arrayOf(recordingId),
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val json = JSONArray(cursor.getString(0))
                        val paths = List(json.length()) { json.getString(it) }
                        paths to cursor.getLong(1)
                    } else null
                } ?: return@withContext
                if (segmentPath !in current.first) {
                    val paths = current.first + segmentPath
                    val currentDuration = current.second.coerceAtLeast(0L)
                    val contribution = durationMs.coerceAtLeast(0L)
                    val nextDuration = if (contribution > Long.MAX_VALUE - currentDuration) {
                        Long.MAX_VALUE
                    } else {
                        currentDuration + contribution
                    }
                    db.update(
                        "recordings",
                        ContentValues().apply {
                            put("segments", JSONArray(paths).toString())
                            put("duration_ms", nextDuration)
                            put("updated_at", System.currentTimeMillis())
                        },
                        "id = ?",
                        arrayOf(recordingId),
                    )
                    markInTransaction(db, "recordings", recordingId)
                    changed = true
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            if (changed) {
                runCatching { onLocalChange?.invoke() }
                notifyChanged()
            }
        }

    suspend fun finishAudioRecording(recordingId: String) = withContext(Dispatchers.IO) {
        helper.writableDatabase.update(
            "recordings",
            ContentValues().apply { put("active", 0); put("updated_at", System.currentTimeMillis()) },
            "id = ?",
            arrayOf(recordingId),
        )
        mark("recordings", recordingId)
        notifyChanged()
    }

    suspend fun recoverInterruptedAudioRecordings() = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val changedIds = db.rawQuery("select id from recordings where active = 1", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        db.update(
            "recordings",
            ContentValues().apply { put("active", 0); put("updated_at", System.currentTimeMillis()) },
            "active = 1",
            null,
        )
        changedIds.forEach { mark("recordings", it) }
        notifyChanged()
    }

    suspend fun renameAudioRecording(recordingId: String, title: String) = withContext(Dispatchers.IO) {
        helper.writableDatabase.update(
            "recordings",
            ContentValues().apply { put("title", title.trim().ifBlank { "Lecture recording" }); put("updated_at", System.currentTimeMillis()) },
            "id = ?",
            arrayOf(recordingId),
        )
        mark("recordings", recordingId)
        notifyChanged()
    }

    suspend fun setAudioRecordingDeleted(recordingId: String, deleted: Boolean) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            if (!deleted) {
                val prior = db.rawQuery("select segments from recordings where id = ?", arrayOf(recordingId)).use { if (it.moveToFirst()) JSONArray(it.getString(0)) else JSONArray() }
                for (index in 0 until prior.length()) {
                    val id = UUID.nameUUIDFromBytes("notepad-audio:$recordingId:$index".toByteArray()).toString()
                    db.rawQuery("select local_path, audio_removed_at from assets where id = ?", arrayOf(id)).use { c ->
                        if (c.moveToFirst() && !c.isNull(1) && !java.io.File(c.getString(0)).isFile) {
                            throw java.io.IOException("This audio expired from cloud storage. Restore its retained local file or a complete backup first.")
                        }
                    }
                }
            }
            db.update("recordings", ContentValues().apply { put("deleted", if (deleted) 1 else 0); put("updated_at", now) }, "id = ?", arrayOf(recordingId))
            markInTransaction(db, "recordings", recordingId)
            if (!deleted) {
                val segments = db.rawQuery("select segments from recordings where id = ?", arrayOf(recordingId)).use { if (it.moveToFirst()) JSONArray(it.getString(0)) else JSONArray() }
                for (index in 0 until segments.length()) {
                    val id = UUID.nameUUIDFromBytes("notepad-audio:$recordingId:$index".toByteArray()).toString()
                    // An old cloud object may have been collected. Re-upload retained local bytes under
                    // a fresh generation, never resurrect a tombstoned storage name.
                    db.update("assets", ContentValues().apply { putNull("storage_key"); putNull("audio_removed_at"); put("audio_generation", now) }, "id = ? and kind = 'audio'", arrayOf(id))
                    mark("assets", id)
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        notifyChanged()
    }

    suspend fun addInkTimestamp(
        recordingId: String,
        pageId: String,
        itemKind: String,
        itemKey: String,
        timeMs: Long,
    ) = withContext(Dispatchers.IO) {
        val inserted = helper.writableDatabase.insertWithOnConflict(
            "ink_timestamps",
            null,
            ContentValues().apply {
                put("recording_id", recordingId)
                put("page_id", pageId)
                put("item_kind", itemKind)
                put("item_key", itemKey)
                put("t_ms", timeMs.coerceAtLeast(0))
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
        if (inserted != -1L) mark("ink_timestamps", listOf("ink", recordingId, pageId, itemKind, itemKey).joinToString(":"))
        notifyChanged()
    }

    /** Remove links whose stroke identity is no longer present; never retarget them by index. */
    suspend fun invalidateStrokeAudioLinks(pageId: String, validKeys: Set<String>) = withContext(Dispatchers.IO) {
        val db = helper.writableDatabase
        val args = mutableListOf(pageId)
        val placeholders = validKeys.joinToString(",") { "?" }
        args += validKeys
        val where = if (validKeys.isEmpty()) {
            "page_id = ? and item_kind = 'stroke'"
        } else {
            "page_id = ? and item_kind = 'stroke' and item_key not in ($placeholders)"
        }
        if (db.delete("ink_timestamps", where, args.toTypedArray()) > 0) notifyChanged()
    }

    suspend fun inkTimestamps(recordingId: String): List<InkTimestamp> = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery(
            "select recording_id, page_id, item_kind, item_key, t_ms from ink_timestamps where recording_id = ? order by t_ms, item_key",
            arrayOf(recordingId),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    InkTimestamp(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getLong(4)),
                )
            }
        }
    }

    suspend fun addAudioMarker(recordingId: String, timeMs: Long, kind: String) = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        helper.writableDatabase.insertOrThrow("audio_markers", null, ContentValues().apply {
            put("id", id)
            put("recording_id", recordingId)
            put("t_ms", timeMs.coerceAtLeast(0))
            put("kind", kind)
        })
        mark("audio_markers", id)
        notifyChanged()
    }

    suspend fun audioMarkers(recordingId: String): List<AudioMarker> = withContext(Dispatchers.IO) {
        helper.readableDatabase.rawQuery(
            "select id, recording_id, t_ms, kind from audio_markers where recording_id = ? order by t_ms",
            arrayOf(recordingId),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(AudioMarker(cursor.getString(0), cursor.getString(1), cursor.getLong(2), cursor.getString(3)))
            }
        }
    }

    private fun maxSortKey(notebookId: String): Double =
        helper.readableDatabase.rawQuery("select coalesce(max(sort_key), 0) from pages where notebook_id = ?", arrayOf(notebookId)).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }

    private fun loadPagesForPage(pageId: String): List<Page> {
        val notebookId = helper.readableDatabase.rawQuery(
            "select notebook_id from pages where id = ? and deleted_at is null",
            arrayOf(pageId),
        ).use { if (it.moveToFirst()) it.getString(0) else return emptyList() }
        return loadPages(notebookId)
    }

    private fun rekeyPages(pages: List<Page>, sortKeys: List<Double>, now: Long) {
        pages.forEachIndexed { index, page ->
            if (page.sortKey != sortKeys[index]) updatePageSortKey(page, sortKeys[index], now)
        }
    }

    private fun updatePageSortKey(page: Page, sortKey: Double, now: Long) {
        helper.writableDatabase.update("pages", ContentValues().apply {
            put("sort_key", sortKey); put("updated_at", now)
        }, "id = ?", arrayOf(page.id))
        mark("pages", page.id)
    }

    private fun touchNotebook(id: String, now: Long) {
        helper.writableDatabase.execSQL("update notebooks set updated_at = ? where id = ?", arrayOf<Any?>(now, id))
        mark("notebooks", id)
    }
}

private fun Cursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)
