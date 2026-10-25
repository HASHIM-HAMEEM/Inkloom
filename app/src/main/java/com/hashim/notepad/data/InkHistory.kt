package com.hashim.notepad.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** A locally recoverable, immutable prior version of one page/layer. */
data class InkHistoryRevision(
    val id: String,
    val pageId: String,
    val layer: Int,
    val revision: Int,
    val strokeCount: Int,
    val data: ByteArray,
    val updatedAt: Long,
    val capturedAt: Long,
    val source: String,
    val restoredAt: Long?,
)

data class InkHistoryPage(
    val revisions: List<InkHistoryRevision>,
    val nextCursor: InkHistoryCursor?,
    val hasMore: Boolean,
)

data class InkHistoryCursor(val capturedAt: Long, val id: String)

/**
 * Local recovery API. The database triggers capture replaced/deleted rows, including rows replaced by
 * an older client. Restore is transactional: it records the current version, writes the selected
 * version, and records the restored result before queueing the page for sync.
 */
class InkHistoryStore(private val repo: NotePadRepository) {
    suspend fun revisions(pageId: String, limit: Int = 100): List<InkHistoryRevision> =
        revisionsPage(pageId, limit).revisions

    /** Read one immutable recovery row without changing the database. */
    suspend fun revision(pageId: String, historyId: String): InkHistoryRevision? = withContext(Dispatchers.IO) {
        repo.helper.readableDatabase.rawQuery(
            "select id,page_id,layer,revision,stroke_count,data,updated_at,captured_at,source,restored_at " +
                "from ink_history where id = ? and page_id = ?",
            arrayOf(historyId, pageId),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.toRevision() else null }
    }

    /** Stable keyset paging remains correct when many journal rows share one millisecond. */
    suspend fun revisionsPage(
        pageId: String,
        limit: Int = 100,
        cursor: InkHistoryCursor? = null,
        includeData: Boolean = true,
    ): InkHistoryPage = withContext(Dispatchers.IO) {
        require(limit in 1..500) { "limit must be between 1 and 500" }
        val where: String
        val args: Array<String>
        if (cursor == null) {
            where = "page_id = ?"
            args = arrayOf(pageId, (limit + 1).toString())
        } else {
            where = "page_id = ? and (captured_at < ? or (captured_at = ? and id < ?))"
            args = arrayOf(pageId, cursor.capturedAt.toString(), cursor.capturedAt.toString(), cursor.id, (limit + 1).toString())
        }
        val dataColumn = if (includeData) "data" else "X'' as data"
        val rows = repo.helper.readableDatabase.rawQuery(
            "select id,page_id,layer,revision,stroke_count,$dataColumn,updated_at,captured_at,source,restored_at " +
                "from ink_history where $where order by captured_at desc, id desc limit ?",
            args,
        ).use { c -> buildList { while (c.moveToNext()) add(c.toRevision()) } }
        val page = rows.take(limit)
        InkHistoryPage(page, page.lastOrNull()?.let { InkHistoryCursor(it.capturedAt, it.id) }, rows.size > limit)
    }

    suspend fun restore(pageId: String, historyId: String): InkHistoryRevision = withContext(Dispatchers.IO) {
        val db = repo.helper.writableDatabase
        db.beginTransaction()
        try {
            val selected = db.rawQuery(
                "select id,page_id,layer,revision,stroke_count,data,updated_at,captured_at,source,restored_at from ink_history where id = ? and page_id = ?",
                arrayOf(historyId, pageId),
            ).use { c -> if (c.moveToFirst()) c.toRevision() else throw IllegalArgumentException("Unknown ink revision") }
            val now = System.currentTimeMillis()
            val current = db.rawQuery(
                "select id,revision,stroke_count,data,updated_at from stroke_batches where page_id = ? and layer = ?",
                arrayOf(pageId, selected.layer.toString()),
            ).use { c -> if (c.moveToFirst()) Current(c.getString(0), c.getInt(1), c.getInt(2), c.getBlob(3), c.getLong(4)) else null }
            // Explicit capture is intentional even though SQLite triggers also capture updates: it
            // labels the version being displaced by a user restore and makes the invariant auditable.
            current?.let {
                record(db, pageId, selected.layer, it.revision, it.strokeCount, it.data, it.updatedAt,
                    source = "restore-current", capturedAt = now)
            }
            val nextRevision = maxOf((current?.revision ?: 0) + 1, selected.revision + 1)
            if (current == null) {
                db.insertOrThrow("stroke_batches", null, ContentValues().apply {
                    put("id", UUID.randomUUID().toString()); put("page_id", pageId); put("layer", selected.layer)
                    put("revision", nextRevision); put("stroke_count", selected.strokeCount); put("data", selected.data); put("updated_at", now)
                })
            } else {
                db.update("stroke_batches", ContentValues().apply {
                    put("revision", nextRevision); put("stroke_count", selected.strokeCount); put("data", selected.data); put("updated_at", now)
                }, "id = ?", arrayOf(current.id))
            }
            val resultId = UUID.randomUUID().toString()
            record(db, pageId, selected.layer, nextRevision, selected.strokeCount, selected.data, now,
                source = "restore-result", capturedAt = now, id = resultId, deduplicate = false)
            db.execSQL("insert or ignore into outbox(table_name,row_id) values ('stroke_batches',?)", arrayOf(pageId))
            // Revoke inference from the displaced ink atomically, before a non-cancellable save
            // can observe the restored strokes with its old still-valid publication token.
            db.delete("recognition_revisions", "page_id = ?", arrayOf(pageId))
            if (db.delete("recognition", "page_id = ? and source = 'ink'", arrayOf(pageId)) > 0) {
                db.execSQL("insert or ignore into outbox(table_name,row_id) values ('recognition',?)", arrayOf(pageId))
            }
            db.setTransactionSuccessful()
            selected.copy(id = resultId, revision = nextRevision, updatedAt = now, capturedAt = now, source = "restore-result", restoredAt = null)
        } finally {
            db.endTransaction()
        }
    }

    private fun android.database.Cursor.toRevision() = InkHistoryRevision(
        id = getString(0), pageId = getString(1), layer = getInt(2), revision = getInt(3),
        strokeCount = getInt(4), data = getBlob(5), updatedAt = getLong(6), capturedAt = getLong(7),
        source = getString(8), restoredAt = if (isNull(9)) null else getLong(9),
    )

    private data class Current(val id: String, val revision: Int, val strokeCount: Int, val data: ByteArray, val updatedAt: Long)

    companion object {
        /** Used by SyncEngine when an equal timestamp has different bytes and local data must win. */
        fun record(
            db: SQLiteDatabase,
            pageId: String,
            layer: Int,
            revision: Int,
            strokeCount: Int,
            data: ByteArray,
            updatedAt: Long,
            source: String,
            capturedAt: Long = System.currentTimeMillis(),
            id: String = UUID.randomUUID().toString(),
            deduplicate: Boolean = true,
        ): String {
            if (deduplicate && db.rawQuery(
                    "select data from ink_history where page_id = ? and layer = ? and stroke_count = ?",
                    arrayOf(pageId, layer.toString(), strokeCount.toString()),
                ).use { c ->
                    var found = false
                    while (c.moveToNext()) if (c.getBlob(0).contentEquals(data)) { found = true; break }
                    found
                }) return id
            db.insertOrThrow("ink_history", null, ContentValues().apply {
                put("id", id); put("page_id", pageId); put("layer", layer); put("revision", revision)
                put("stroke_count", strokeCount); put("data", data); put("updated_at", updatedAt); put("captured_at", capturedAt); put("source", source)
            })
            return id
        }

        /** Remote rows use their server UUID as the local key, so replaying a page is idempotent. */
        fun recordRemote(
            db: SQLiteDatabase,
            id: String,
            pageId: String,
            layer: Int,
            revision: Int,
            strokeCount: Int,
            data: ByteArray,
            updatedAt: Long,
            capturedAt: Long,
            source: String,
        ) {
            db.insertWithOnConflict("ink_history", null, ContentValues().apply {
                put("id", id); put("page_id", pageId); put("layer", layer); put("revision", revision)
                put("stroke_count", strokeCount); put("data", data); put("updated_at", updatedAt)
                put("captured_at", capturedAt); put("source", source)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }
}
