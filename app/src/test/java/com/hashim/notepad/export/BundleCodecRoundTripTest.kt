package com.hashim.notepad.export

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.audio.AudioSegmentFiles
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
class BundleCodecRoundTripTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        NotePadRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        context.deleteDatabase("notepad.db")
        File(context.filesDir, "assets").deleteRecursively()
        File(context.filesDir, "audio").deleteRecursively()
        repo = NotePadRepository.get(context)
    }

    @Test fun v2RoundTripKeepsPairedNotebookLayersAudioMarkersAndBytes() = runBlocking {
        val db = repo.helper.writableDatabase
        val now = 100L
        insert(db, "folders", cv("id" to "folder", "name" to "Study", "created_at" to now, "updated_at" to now))
        insert(db, "tags", cv("id" to "tag", "name" to "biology", "created_at" to now, "updated_at" to now))
        insert(db, "notebooks", cv("id" to "left", "title" to "Left", "folder_id" to "folder", "created_at" to now, "updated_at" to now))
        insert(db, "notebooks", cv("id" to "right", "title" to "Right", "created_at" to now, "updated_at" to now))
        insert(db, "notebook_tags", cv("id" to "nt", "notebook_id" to "left", "tag_id" to "tag", "updated_at" to now))
        insert(db, "pages", cv("id" to "p-left", "notebook_id" to "left", "sort_key" to 0.0, "kind" to "blank", "created_at" to now, "updated_at" to now))
        insert(db, "pages", cv("id" to "p-right", "notebook_id" to "right", "sort_key" to 0.0, "kind" to "blank", "created_at" to now, "updated_at" to now))
        val image = File(context.filesDir, "source-image.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        insert(db, "assets", cv("id" to "image-asset", "kind" to "image", "local_path" to image.absolutePath, "byte_size" to image.length(), "sha256" to "01020304", "created_at" to now))
        // The exporter verifies the declared digest; use the actual value in the fixture.
        db.update("assets", cv("sha256" to sha256(image)), "id = ?", arrayOf("image-asset"))
        db.update("pages", cv("asset_id" to "image-asset"), "id = ?", arrayOf("p-left"))
        insert(db, "page_images", cv("id" to "pi", "page_id" to "p-left", "asset_id" to "image-asset", "x_pt" to 1.0, "y_pt" to 2.0, "w_pt" to 3.0, "h_pt" to 4.0, "updated_at" to now))
        insert(db, "stroke_batches", cv("id" to "stroke-0", "page_id" to "p-left", "layer" to 0, "revision" to 4, "stroke_count" to 1, "data" to byteArrayOf(9, 8), "updated_at" to now))
        insert(db, "stroke_batches", cv("id" to "stroke-1", "page_id" to "p-left", "layer" to 1, "revision" to 5, "stroke_count" to 2, "data" to byteArrayOf(7, 6, 5), "updated_at" to now))
        val audio = File(context.filesDir, "audio/r1/clip.m4a").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(20, 21, 22, 23)) }
        insert(db, "recordings", cv("id" to "r1", "notebook_id" to "left", "title" to "Lecture", "started_at" to now, "duration_ms" to 4000L, "segments" to "[\"clip.m4a\"]", "active" to 0, "updated_at" to now))
        insert(db, "ink_timestamps", cv("recording_id" to "r1", "page_id" to "p-left", "item_kind" to "stroke", "item_key" to "stroke-1", "t_ms" to 1200L))
        insert(db, "audio_markers", cv("id" to "marker", "recording_id" to "r1", "t_ms" to 1300L, "kind" to "bookmark"))
        insert(db, "split_pairs", cv("id" to "pair", "left_notebook_id" to "left", "right_notebook_id" to "right", "divider_ratio" to 0.4, "swapped" to 0, "updated_at" to now))
        val output = ByteArrayOutputStream()
        BundleCodec(context, repo).export("left", output)
        db.delete("notebooks", "id in (?, ?)", arrayOf("left", "right"))
        db.delete("assets", null, null)
        image.delete(); audio.delete()
        assertEquals("left", BundleCodec(context, repo).import(ByteArrayInputStream(output.toByteArray())))
        assertEquals(2L, count(db, "notebooks")); assertEquals(2L, count(db, "pages"))
        assertEquals(2L, count(db, "stroke_batches")); assertEquals(1L, count(db, "ink_timestamps")); assertEquals(1L, count(db, "audio_markers"))
        assertArrayEquals(byteArrayOf(7, 6, 5), db.rawQuery("select data from stroke_batches where id='stroke-1'", null).use { it.moveToFirst(); it.getBlob(0) })
        val restored = AudioSegmentFiles.resolve(context.filesDir, "r1", "clip.m4a")
        assertTrue(restored != null && restored.isFile)
        assertArrayEquals(byteArrayOf(20, 21, 22, 23), restored!!.readBytes())
    }

    @Test fun legacyV1NotebookStillImportsWithMetadataDefaults() = runBlocking {
        val now = 200L
        val notebook = JSONObject().put("id", "legacy").put("title", "Old").put("created_at", now).put("updated_at", now)
        val page = JSONObject().put("id", "legacy-page").put("notebook_id", "legacy").put("sort_key", 0).put("kind", "pdf").put("created_at", now).put("updated_at", now)
        val root = JSONObject().put("notebook", notebook).put("pages", JSONArray().put(page)).put("text_blocks", JSONArray()).put("page_images", JSONArray()).put("recognition", JSONArray()).put("pdf_marks", JSONArray()).put("assets", JSONArray())
        val bytes = zipOf(BUNDLE_MANIFEST_ENTRY to "{\"format\":\"$BUNDLE_FORMAT\",\"version\":1}", "notebook.json" to root.toString())
        assertEquals("legacy", BundleCodec(context, repo).import(ByteArrayInputStream(bytes)))
        assertEquals("pdf", repo.helper.readableDatabase.rawQuery("select document_kind from notebooks where id='legacy'", null).use { it.moveToFirst(); it.getString(0) })
    }

    @Test fun missingAssetRollsBackBeforeDatabaseMutation() = runBlocking {
        val now = 300L
        val notebook = JSONObject().put("id", "bad").put("title", "Bad").put("created_at", now).put("updated_at", now)
        val asset = JSONObject().put("id", "missing").put("kind", "image").put("local_path", "/does/not/exist").put("byte_size", 2).put("sha256", "00") .put("created_at", now)
        val tables = JSONObject().put("notebooks", JSONArray().put(notebook)).put("pages", JSONArray()).put("assets", JSONArray().put(asset))
        val root = JSONObject().put("tables", tables).put("asset_files", JSONArray())
        val bytes = zipOf(BUNDLE_MANIFEST_ENTRY to "{\"format\":\"$BUNDLE_FORMAT\",\"version\":2,\"notebook_id\":\"bad\"}", "notebook.json" to root.toString())
        runCatching { BundleCodec(context, repo).import(ByteArrayInputStream(bytes)) }.onSuccess { error("expected rejection") }
        assertEquals(0L, count(repo.helper.readableDatabase, "notebooks"))
    }

    @Test fun databaseFailureRollsBackAllRows() = runBlocking {
        val now = 350L
        val notebook = JSONObject().put("id", "rollback").put("title", "Rollback").put("created_at", now).put("updated_at", now)
        // Missing pages.created_at is a SQLite NOT NULL failure after the notebook insert.
        val page = JSONObject().put("id", "broken-page").put("notebook_id", "rollback").put("sort_key", 0).put("kind", "blank")
        val tables = JSONObject().put("notebooks", JSONArray().put(notebook)).put("pages", JSONArray().put(page)).put("assets", JSONArray())
        val root = JSONObject().put("tables", tables).put("asset_files", JSONArray())
        val bytes = zipOf(BUNDLE_MANIFEST_ENTRY to "{\"format\":\"$BUNDLE_FORMAT\",\"version\":2,\"notebook_id\":\"rollback\"}", "notebook.json" to root.toString())
        runCatching { BundleCodec(context, repo).import(ByteArrayInputStream(bytes)) }.onSuccess { error("expected transaction failure") }
        assertEquals(0L, count(repo.helper.readableDatabase, "notebooks"))
        assertEquals(0L, count(repo.helper.readableDatabase, "pages"))
    }

    @Test fun maliciousTraversalEntryIsRejectedBeforeExtraction() = runBlocking {
        val bytes = zipOf(BUNDLE_MANIFEST_ENTRY to "{\"format\":\"$BUNDLE_FORMAT\",\"version\":1}", "notebook.json" to "{}", "assets/../../escape" to "bad")
        runCatching { BundleCodec(context, repo).import(ByteArrayInputStream(bytes)) }.onSuccess { error("expected rejection") }
        assertFalse(File(context.filesDir.parentFile, "escape").exists())
    }

    private fun insert(db: android.database.sqlite.SQLiteDatabase, table: String, values: ContentValues) { db.insertOrThrow(table, null, values) }
    private fun cv(vararg pairs: Pair<String, Any?>) = ContentValues().also { out -> pairs.forEach { (k, v) -> when (v) { null -> out.putNull(k); is String -> out.put(k, v); is Int -> out.put(k, v); is Long -> out.put(k, v); is Double -> out.put(k, v); is Float -> out.put(k, v); is ByteArray -> out.put(k, v) } } }
    private fun count(db: android.database.sqlite.SQLiteDatabase, table: String) = db.rawQuery("select count(*) from $table", null).use { it.moveToFirst(); it.getLong(0) }
    private fun zipOf(vararg entries: Pair<String, String>) = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { zip -> entries.forEach { (name, data) -> zip.putNextEntry(ZipEntry(name)); zip.write(data.toByteArray()); zip.closeEntry() } } }.toByteArray()
    private fun sha256(file: File): String = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
}
