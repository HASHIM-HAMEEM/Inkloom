package com.hashim.notepad.export

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.NotePadRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ07BundleRestoreOutboxTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        listOf("review-q07-source.db", "review-q07-target.db", "review-q07-rollback.db").forEach(context::deleteDatabase)
        File(context.filesDir, "assets").deleteRecursively()
        File(context.filesDir, "audio").deleteRecursively()
    }

    @Test
    fun v2RestoreQueuesCompleteClosureWithGroupedKeysAndSchedulesAfterCommit() = runBlocking {
        val bundle = sourceBundle()
        val targetName = "review-q07-target.db"
        val target = NotePadRepository(context, targetName)
        var scheduled = 0
        var callbackSawCommittedRows = false
        target.onLocalChange = {
            scheduled++
            // A second SQLite connection cannot observe rows from an open transaction. This
            // proves the callback is reached only after importTables' transaction commits.
            val observer = NotePadRepository(context, targetName)
            callbackSawCommittedRows = count(observer.helper.readableDatabase, "outbox") > 0
        }

        assertEquals("q07-left", BundleCodec(context, target).import(ByteArrayInputStream(bundle)))

        assertEquals(1, scheduled)
        assertTrue(callbackSawCommittedRows)
        val expected = setOf(
            "assets/asset-q07", "folders/folder-q07", "tags/tag-q07", "notebooks/q07-left", "notebooks/q07-right",
            "pages/page-q07-left", "pages/page-q07-right", "split_pairs/pair-q07", "recordings/recording-q07",
            "notebook_tags/link-q07", "ink_timestamps/ink:recording-q07:page-q07-left:stroke:stroke-q07",
            "audio_markers/marker-q07", "stroke_batches/page-q07-left", "text_blocks/text-q07",
            "page_images/image-q07", "recognition/page-q07-left", "pdf_marks/mark-q07",
        )
        assertEquals(expected, outboxKeys(target.helper.readableDatabase))
        target.helper.readableDatabase.rawQuery("select storage_key, local_path from assets where id = 'asset-q07'", null).use {
            assertTrue(it.moveToFirst())
            assertTrue(it.isNull(0))
            val local = File(it.getString(1))
            assertTrue(local.isFile)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), local.readBytes())
        }
    }

    @Test
    fun repeatedRestorePreservesUnrelatedChildrenAndNaturalChildIdentity() = runBlocking {
        val bundle = sourceBundle()
        val target = NotePadRepository(context, "review-q07-target.db")
        val db = target.helper.writableDatabase
        insert(db, "notebooks", cv("id" to "q07-left", "title" to "Q07 left", "created_at" to 100L, "updated_at" to 100L))
        insert(db, "pages", cv("id" to "local-child", "notebook_id" to "q07-left", "sort_key" to 9.0, "kind" to "blank", "created_at" to 100L, "updated_at" to 100L))
        insert(db, "pages", cv("id" to "page-q07-left", "notebook_id" to "q07-left", "sort_key" to 1.0, "kind" to "blank", "created_at" to 100L, "updated_at" to 100L))
        insert(db, "stroke_batches", cv("id" to "local-stroke", "page_id" to "page-q07-left", "layer" to 0, "revision" to 1, "stroke_count" to 1, "data" to byteArrayOf(9), "updated_at" to 100L))

        BundleCodec(context, target).import(ByteArrayInputStream(bundle))
        BundleCodec(context, target).import(ByteArrayInputStream(bundle))

        assertEquals(3L, count(db, "pages"))
        assertEquals(1L, count(db, "pages where id = 'local-child'"))
        assertEquals(1L, count(db, "stroke_batches where page_id = 'page-q07-left'"))
        db.rawQuery("select id, data from stroke_batches where page_id = 'page-q07-left' and layer = 0", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("local-stroke", it.getString(0))
            assertArrayEquals(byteArrayOf(1, 2), it.getBlob(1))
        }
        assertEquals(2L, count(db, "notebooks"))
        assertEquals(2L, count(db, "pages where notebook_id = 'q07-left'"))
    }

    @Test
    fun childIdBoundToAnotherNotebookIsRejectedWithoutMutation() = runBlocking {
        val bundle = sourceBundle()
        val target = NotePadRepository(context, "review-q07-target.db")
        val db = target.helper.writableDatabase
        insert(db, "notebooks", cv("id" to "unrelated-q07", "title" to "Unrelated", "created_at" to 1L, "updated_at" to 1L))
        insert(db, "pages", cv("id" to "page-q07-left", "notebook_id" to "unrelated-q07", "sort_key" to 0.0, "kind" to "blank", "created_at" to 1L, "updated_at" to 1L))

        assertTrue(runCatching { BundleCodec(context, target).import(ByteArrayInputStream(bundle)) }.isFailure)
        assertEquals(1L, count(db, "notebooks"))
        assertEquals(1L, count(db, "pages"))
        db.rawQuery("select notebook_id from pages where id = 'page-q07-left'", null).use {
            assertTrue(it.moveToFirst())
            assertEquals("unrelated-q07", it.getString(0))
        }
        assertEquals(0L, count(db, "outbox"))
    }

    @Test
    fun failedImportRollsBackImportedRowsOutboxAndSchedule() = runBlocking {
        val target = NotePadRepository(context, "review-q07-rollback.db")
        var scheduled = 0
        target.onLocalChange = { scheduled++ }
        val notebook = JSONObject().put("id", "rollback-q07").put("title", "Rollback").put("created_at", 1).put("updated_at", 1)
        val brokenPage = JSONObject().put("id", "broken-q07-page").put("notebook_id", "rollback-q07").put("sort_key", 0).put("kind", "blank")
        val tables = JSONObject().put("notebooks", JSONArray().put(notebook)).put("pages", JSONArray().put(brokenPage)).put("assets", JSONArray())
        val root = JSONObject().put("tables", tables).put("asset_files", JSONArray())
        val archive = zipOf(
            "manifest.json" to JSONObject().put("format", BUNDLE_FORMAT).put("version", 2).put("notebook_id", "rollback-q07").toString(),
            "notebook.json" to root.toString(),
        )

        assertTrue(runCatching { BundleCodec(context, target).import(ByteArrayInputStream(archive)) }.isFailure)
        assertEquals(0L, count(target.helper.readableDatabase, "notebooks"))
        assertEquals(0L, count(target.helper.readableDatabase, "pages"))
        assertEquals(0L, count(target.helper.readableDatabase, "outbox"))
        assertEquals(0, scheduled)
    }

    private suspend fun sourceBundle(): ByteArray {
        val source = NotePadRepository(context, "review-q07-source.db")
        val db = source.helper.writableDatabase
        val now = 100L
        insert(db, "folders", cv("id" to "folder-q07", "name" to "Q07", "created_at" to now, "updated_at" to now))
        insert(db, "tags", cv("id" to "tag-q07", "name" to "repair", "created_at" to now, "updated_at" to now))
        insert(db, "notebooks", cv("id" to "q07-left", "title" to "Q07 left", "folder_id" to "folder-q07", "created_at" to now, "updated_at" to now))
        insert(db, "notebooks", cv("id" to "q07-right", "title" to "Q07 right", "created_at" to now, "updated_at" to now))
        insert(db, "notebook_tags", cv("id" to "link-q07", "notebook_id" to "q07-left", "tag_id" to "tag-q07", "updated_at" to now))
        insert(db, "pages", cv("id" to "page-q07-left", "notebook_id" to "q07-left", "sort_key" to 0.0, "kind" to "blank", "created_at" to now, "updated_at" to now))
        insert(db, "pages", cv("id" to "page-q07-right", "notebook_id" to "q07-right", "sort_key" to 0.0, "kind" to "blank", "created_at" to now, "updated_at" to now))
        val sourceBytes = File(context.filesDir, "q07-source-image.bin").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        insert(db, "assets", cv("id" to "asset-q07", "kind" to "image", "local_path" to sourceBytes.absolutePath, "storage_key" to "other-account/asset-q07", "byte_size" to sourceBytes.length(), "sha256" to sha256(sourceBytes), "created_at" to now))
        db.update("pages", cv("asset_id" to "asset-q07"), "id = ?", arrayOf("page-q07-left"))
        insert(db, "page_images", cv("id" to "image-q07", "page_id" to "page-q07-left", "asset_id" to "asset-q07", "x_pt" to 1.0, "y_pt" to 2.0, "w_pt" to 3.0, "h_pt" to 4.0, "updated_at" to now))
        insert(db, "stroke_batches", cv("id" to "stroke-q07", "page_id" to "page-q07-left", "layer" to 0, "revision" to 2, "stroke_count" to 1, "data" to byteArrayOf(1, 2), "updated_at" to now))
        insert(db, "text_blocks", cv("id" to "text-q07", "page_id" to "page-q07-left", "x_pt" to 1.0, "y_pt" to 2.0, "w_pt" to 3.0, "direction" to "auto", "content" to "restored", "updated_at" to now))
        insert(db, "recognition", cv("id" to "recognition-q07", "page_id" to "page-q07-left", "source" to "ink", "language" to "en", "text" to "restored ink", "updated_at" to now))
        insert(db, "pdf_marks", cv("id" to "mark-q07", "notebook_id" to "q07-left", "page_id" to "page-q07-left", "kind" to "highlight", "color_argb" to 1, "quads" to "[]", "text" to "mark", "created_at" to now, "updated_at" to now))
        insert(db, "split_pairs", cv("id" to "pair-q07", "left_notebook_id" to "q07-left", "right_notebook_id" to "q07-right", "divider_ratio" to 0.5, "swapped" to 0, "updated_at" to now))
        insert(db, "recordings", cv("id" to "recording-q07", "notebook_id" to "q07-left", "title" to "recording", "started_at" to now, "duration_ms" to 10L, "segments" to "[]", "deleted" to 0, "active" to 0, "updated_at" to now))
        insert(db, "ink_timestamps", cv("recording_id" to "recording-q07", "page_id" to "page-q07-left", "item_kind" to "stroke", "item_key" to "stroke-q07", "t_ms" to 7L))
        insert(db, "audio_markers", cv("id" to "marker-q07", "recording_id" to "recording-q07", "t_ms" to 8L, "kind" to "bookmark"))
        return ByteArrayOutputStream().also { BundleCodec(context, source).export("q07-left", it) }.toByteArray()
    }

    private fun outboxKeys(db: android.database.sqlite.SQLiteDatabase): Set<String> = db.rawQuery("select table_name || '/' || row_id from outbox", null).use {
        buildSet { while (it.moveToNext()) add(it.getString(0)) }
    }

    private fun insert(db: android.database.sqlite.SQLiteDatabase, table: String, values: ContentValues) {
        db.insertOrThrow(table, null, values)
    }

    private fun cv(vararg pairs: Pair<String, Any?>) = ContentValues().also { out ->
        pairs.forEach { (key, value) -> when (value) {
            null -> out.putNull(key)
            is String -> out.put(key, value)
            is Int -> out.put(key, value)
            is Long -> out.put(key, value)
            is Double -> out.put(key, value)
            is Float -> out.put(key, value)
            is ByteArray -> out.put(key, value)
        } }
    }

    private fun count(db: android.database.sqlite.SQLiteDatabase, tableOrWhere: String): Long = db.rawQuery("select count(*) from $tableOrWhere", null).use {
        it.moveToFirst(); it.getLong(0)
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name, data) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(data.toByteArray()); zip.closeEntry()
        } }
    }.toByteArray()

    private fun sha256(file: File): String = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
}
