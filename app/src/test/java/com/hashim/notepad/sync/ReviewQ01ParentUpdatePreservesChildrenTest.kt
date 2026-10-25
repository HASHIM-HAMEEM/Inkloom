package com.hashim.notepad.sync

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.InkHistoryStore
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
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
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ01ParentUpdatePreservesChildrenTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var authSecrets: JceProtectedSecretStore
    private val key = Random(401).nextBytes(32)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE).edit().clear().commit()
        authSecrets = JceProtectedSecretStore(
            context.getSharedPreferences("q01-captured-protected-session", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
            ByteArray(32) { (it + 17).toByte() },
        )
        authSecrets.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject().put("user_id", "q01-user").put("email", "q01@example.com")
                .put("access_token", "q01-token").put("refresh_token", "q01-refresh")
                .put("expires_at", System.currentTimeMillis() + 3_600_000)
                .toString().toByteArray(Charsets.UTF_8),
        )
        NotePadRepository::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            set(null, null)
        }
        context.deleteDatabase("notepad.db")
        repo = NotePadRepository.get(context)
    }

    private fun engine(transport: SyncJsonTransport? = null) =
        if (transport == null) SyncEngine(context, repo, AuthManager(context, authSecrets)) { key }
        else SyncEngine(context, repo, AuthManager(context, authSecrets), { key }, transport)

    private fun remoteNotebook(id: String, title: String, updatedAt: String) = JSONObject().apply {
        put("id", id)
        put("title_enc", SyncEngine.hex(Crypto.encryptText(key, title)))
        put("cover_color", "#123456")
        put("language", "ar")
        put("sort_order", 0)
        put("created_at", "2025-01-01T00:00:00Z")
        put("updated_at", updatedAt)
        put("deleted_at", JSONObject.NULL)
        put("sync_version", 1)
    }

    private fun remotePage(id: String, notebookId: String, updatedAt: String) = JSONObject().apply {
        put("id", id)
        put("notebook_id", notebookId)
        put("sort_key", 1.0)
        put("kind", "blank")
        put("asset_id", JSONObject.NULL)
        put("pdf_page_index", JSONObject.NULL)
        put("width_pt", 595.0)
        put("height_pt", 842.0)
        put("rotation", 90)
        put("bookmarked", true)
        put("created_at", "2025-01-01T00:00:00Z")
        put("updated_at", updatedAt)
        put("deleted_at", JSONObject.NULL)
        put("sync_version", 1)
    }

    private fun remoteRecording(id: String, notebookId: String, updatedAt: String) = JSONObject().apply {
        put("id", id)
        put("notebook_id", notebookId)
        put("title_enc", SyncEngine.hex(Crypto.encryptText(key, "Remote title")))
        put("started_at", "2025-01-01T00:00:00Z")
        put("duration_ms", 9000)
        put("active", false)
        put("deleted", false)
        put("updated_at", updatedAt)
        put("sync_version", 1)
    }

    private fun count(table: String, where: String? = null): Long =
        DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, table, where)

    @Test
    fun ReviewQ01_newerParentMetadataPreservesEveryDependentPayload() = runBlocking {
        val notebook = repo.createNotebook("Local title", null)
        val otherNotebook = repo.createNotebook("Other", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        val recording = "q01-recording"
        repo.createAudioRecording(recording, notebook, "Local recording", startedAt = 10L)
        repo.saveStrokes(page, byteArrayOf(1, 2, 3), 3, layer = 0)
        repo.addTextBlock(page, 10f, 20f, 100f, "local text")
        repo.addInkTimestamp(recording, page, "stroke", "s1", 123L)
        repo.addAudioMarker(recording, 456L, "bookmark")

        val db = repo.helper.writableDatabase
        val assetFile = File(context.filesDir, "q01-image.bin").apply { writeBytes(byteArrayOf(8, 7, 6)) }
        db.insertOrThrow("assets", null, ContentValues().apply {
            put("id", "q01-image-asset"); put("kind", "image"); put("local_path", assetFile.absolutePath)
            put("storage_key", "q01/image"); put("byte_size", assetFile.length()); put("sha256", "q01-hash")
            putNull("page_count"); put("name", "image"); put("created_at", 10L)
        })
        db.insertOrThrow("page_images", null, ContentValues().apply {
            put("id", "q01-page-image"); put("page_id", page); put("asset_id", "q01-image-asset")
            put("x_pt", 1f); put("y_pt", 2f); put("w_pt", 3f); put("h_pt", 4f); put("updated_at", 10L)
        })
        db.insertOrThrow("recognition", null, ContentValues().apply {
            put("id", "q01-recognition"); put("page_id", page); put("source", "digital-ink")
            put("language", "en"); put("text", "recognized"); put("updated_at", 10L)
        })
        db.insertOrThrow("pdf_marks", null, ContentValues().apply {
            put("id", "q01-mark"); put("notebook_id", notebook); put("page_id", page); put("kind", "highlight")
            put("color_argb", 0x66FFFF00); put("quads", "[0,0,1,1]"); putNull("char_start"); putNull("char_end")
            put("text", "marked"); putNull("note"); put("created_at", 10L); put("updated_at", 10L); put("deleted", 0)
        })
        InkHistoryStore.record(db, page, 0, 1, 3, byteArrayOf(0, 9), 10L, "q01-fixture", capturedAt = 10L)
        db.insertOrThrow("tags", null, ContentValues().apply {
            put("id", "q01-tag"); put("name", "tag"); put("created_at", 10L); put("updated_at", 10L)
        })
        db.insertOrThrow("notebook_tags", null, ContentValues().apply {
            put("id", "q01-notebook-tag"); put("notebook_id", notebook); put("tag_id", "q01-tag"); put("updated_at", 10L)
        })
        db.insertOrThrow("split_pairs", null, ContentValues().apply {
            put("id", "q01-split"); put("left_notebook_id", notebook); put("right_notebook_id", otherNotebook)
            put("divider_ratio", 0.5); put("swapped", 0); put("updated_at", 10L); put("deleted", 0)
        })

        val sync = engine()
        acknowledgeAlreadySyncedFixture(sync, repo, "q01-user", "notebooks", notebook, serverVersion = 0L)
        assertTrue(sync.applyRemote("notebooks", remoteNotebook(notebook, "Remote title", "2099-01-01T00:00:00Z"), key, "token"))
        assertEquals("Remote title", db.rawQuery("select title from notebooks where id = ?", arrayOf(notebook)).use { it.moveToFirst(); it.getString(0) })
        assertEquals(1L, count("pages", "id = '$page'"))
        assertEquals(1L, count("stroke_batches", "page_id = '$page'"))
        assertEquals(1L, count("text_blocks", "page_id = '$page'"))
        assertEquals(1L, count("page_images", "page_id = '$page'"))
        assertEquals(1L, count("recognition", "page_id = '$page' and source = 'digital-ink'"))
        assertEquals(1L, count("pdf_marks", "page_id = '$page'"))
        assertEquals(1L, count("ink_history", "page_id = '$page'"))
        assertEquals(1L, count("recordings", "id = '$recording'"))
        assertEquals(1L, count("ink_timestamps", "recording_id = '$recording'"))
        assertEquals(1L, count("audio_markers", "recording_id = '$recording'"))
        assertEquals(1L, count("notebook_tags", "notebook_id = '$notebook'"))
        assertEquals(1L, count("split_pairs", "id = 'q01-split'"))
        assertArrayEquals(byteArrayOf(1, 2, 3), repo.loadStrokes(page))
        assertEquals("local text", db.rawQuery("select content from text_blocks where page_id = ?", arrayOf(page)).use { it.moveToFirst(); it.getString(0) })
        assertEquals("q01-image-asset", db.rawQuery("select asset_id from page_images where id = 'q01-page-image'", null).use { it.moveToFirst(); it.getString(0) })
        assertEquals("recognized", db.rawQuery("select text from recognition where id = 'q01-recognition'", null).use { it.moveToFirst(); it.getString(0) })
        assertEquals("marked", db.rawQuery("select text from pdf_marks where id = 'q01-mark'", null).use { it.moveToFirst(); it.getString(0) })
        assertEquals(123L, repo.inkTimestamps(recording).single().timeMs)
        assertEquals(456L, repo.audioMarkers(recording).single().timeMs)
        assertEquals(byteArrayOf(0, 9).toList(), db.rawQuery("select data from ink_history where page_id = ?", arrayOf(page)).use { it.moveToFirst(); it.getBlob(0).toList() })

        acknowledgeAlreadySyncedFixture(sync, repo, "q01-user", "pages", page, serverVersion = 0L)
        assertTrue(sync.applyRemote("pages", remotePage(page, notebook, "2099-01-02T00:00:00Z"), key, "token"))
        assertEquals(90, db.rawQuery("select rotation from pages where id = ?", arrayOf(page)).use { it.moveToFirst(); it.getInt(0) })
        assertEquals(1L, count("stroke_batches", "page_id = '$page'"))
        assertEquals(1L, count("text_blocks", "page_id = '$page'"))
        assertEquals(1L, count("page_images", "page_id = '$page'"))
        assertEquals(1L, count("recognition", "page_id = '$page' and source = 'digital-ink'"))
        assertEquals(1L, count("pdf_marks", "page_id = '$page'"))
        assertEquals(1L, count("ink_history", "page_id = '$page'"))
        assertArrayEquals(byteArrayOf(1, 2, 3), repo.loadStrokes(page))

        acknowledgeAlreadySyncedFixture(sync, repo, "q01-user", "recordings", recording, serverVersion = 0L)
        assertTrue(sync.applyRemote("recordings", remoteRecording(recording, notebook, "2099-01-03T00:00:00Z"), key, "token"))
        assertEquals(1L, count("recordings", "id = '$recording'"))
        assertEquals(1L, count("ink_timestamps", "recording_id = '$recording'"))
        assertEquals(1L, count("audio_markers", "recording_id = '$recording'"))
        assertEquals("Remote title", db.rawQuery("select title from recordings where id = ?", arrayOf(recording)).use { it.moveToFirst(); it.getString(0) })
    }

    @Test
    fun ReviewQ01_newerPageMetadataPreservesStrokeTextImageRecognitionMarkAndHistory() = runBlocking {
        val notebook = repo.createNotebook("Notebook", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        repo.saveStrokes(page, byteArrayOf(4, 5, 6), 3)
        val db = repo.helper.writableDatabase
        db.insertOrThrow("text_blocks", null, ContentValues().apply {
            put("id", "q01-page-text"); put("page_id", page); put("x_pt", 1f); put("y_pt", 2f); put("w_pt", 3f)
            put("direction", "auto"); put("content", "keep"); put("updated_at", 10L)
        })
        db.insertOrThrow("assets", null, ContentValues().apply {
            put("id", "q01-page-asset"); put("kind", "image"); put("local_path", "/tmp/q01-page-image")
            put("storage_key", "q01/page-image"); put("byte_size", 1L); put("sha256", "hash"); putNull("page_count"); put("created_at", 10L)
        })
        db.insertOrThrow("page_images", null, ContentValues().apply {
            put("id", "q01-page-image"); put("page_id", page); put("asset_id", "q01-page-asset")
            put("x_pt", 1f); put("y_pt", 2f); put("w_pt", 3f); put("h_pt", 4f); put("updated_at", 10L)
        })
        db.insertOrThrow("recognition", null, ContentValues().apply {
            put("id", "q01-page-recognition"); put("page_id", page); put("source", "digital-ink")
            put("language", "en"); put("text", "keep recognition"); put("updated_at", 10L)
        })
        db.insertOrThrow("pdf_marks", null, ContentValues().apply {
            put("id", "q01-page-mark"); put("notebook_id", notebook); put("page_id", page); put("kind", "highlight")
            put("color_argb", 1); put("quads", "[]"); putNull("char_start"); putNull("char_end"); put("text", "keep mark")
            putNull("note"); put("created_at", 10L); put("updated_at", 10L); put("deleted", 0)
        })
        InkHistoryStore.record(db, page, 0, 1, 3, byteArrayOf(9), 10L, "q01-page-history", capturedAt = 10L)

        val sync = engine()
        acknowledgeAlreadySyncedFixture(sync, repo, "q01-user", "pages", page, serverVersion = 0L)
        assertTrue(sync.applyRemote("pages", remotePage(page, notebook, "2099-02-01T00:00:00Z"), key, "token"))
        assertEquals(90, db.rawQuery("select rotation from pages where id = ?", arrayOf(page)).use { it.moveToFirst(); it.getInt(0) })
        assertArrayEquals(byteArrayOf(4, 5, 6), repo.loadStrokes(page))
        assertEquals(1L, count("text_blocks", "page_id = '$page'"))
        assertEquals(1L, count("page_images", "page_id = '$page'"))
        assertEquals(1L, count("recognition", "page_id = '$page' and source = 'digital-ink'"))
        assertEquals(1L, count("pdf_marks", "page_id = '$page'"))
        assertEquals(1L, count("ink_history", "page_id = '$page'"))
    }

    @Test
    fun ReviewQ01_newerRecordingMetadataPreservesTimestampAndMarkerChildren() = runBlocking {
        val notebook = repo.createNotebook("Notebook", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        val recording = "q01-recording-only"
        repo.createAudioRecording(recording, notebook, "Local", startedAt = 10L)
        repo.addInkTimestamp(recording, page, "stroke", "s1", 123L)
        repo.addAudioMarker(recording, 456L, "bookmark")

        val sync = engine()
        acknowledgeAlreadySyncedFixture(sync, repo, "q01-user", "recordings", recording, serverVersion = 0L)
        assertTrue(sync.applyRemote("recordings", remoteRecording(recording, notebook, "2099-03-01T00:00:00Z"), key, "token"))
        assertEquals("Remote title", repo.helper.readableDatabase.rawQuery("select title from recordings where id = ?", arrayOf(recording)).use { it.moveToFirst(); it.getString(0) })
        assertEquals(1L, count("ink_timestamps", "recording_id = '$recording'"))
        assertEquals(1L, count("audio_markers", "recording_id = '$recording'"))
        assertEquals(123L, repo.inkTimestamps(recording).single().timeMs)
        assertEquals(456L, repo.audioMarkers(recording).single().timeMs)
    }

    @Test
    fun ReviewQ01_failedParentApplyDoesNotAdvancePullCursor() = runBlocking {
        val notebook = repo.createNotebook("Local", null)
        val malformed = remoteNotebook("remote-parent", "Remote", "2099-01-04T00:00:00Z")
            .put("title_enc", "not-hex")
        var notebookRequest = 0
        val server = VersionedSyncTestServer("q01-user")
        val transport = SyncJsonTransport { method, path, token, requestBody, headers ->
            if (method == "GET" && path.startsWith("/rest/v1/notebooks?") && notebookRequest++ == 0) {
                HttpResponse(200, JSONArray().put(malformed).toString().toByteArray())
            } else server.json(method, path, token, requestBody, headers)
        }

        var failed = false
        try {
            engine(transport).sync()
        } catch (_: Throwable) {
            failed = true
        }
        assertTrue("malformed parent must fail the pull", failed)
        assertFalse(dbHasNotebook("remote-parent"))
        assertEquals(null, engine().meta("pull.notebooks"))
        assertTrue(dbHasNotebook(notebook))
    }

    @Test
    fun ReviewQ01_successfulParentApplyAcknowledgesCursorAfterCommit() = runBlocking {
        val remote = remoteNotebook("remote-parent", "Remote", "2099-01-05T00:00:00Z")
        val server = VersionedSyncTestServer("q01-user")
        server.seed("notebooks", remote, 17)
        val transport = server

        engine(transport).sync()
        assertEquals(null, engine().meta("pull.notebooks"))
        assertTrue(repo.helper.readableDatabase.rawQuery(
            "select 1 from ${SyncConvergence.LOCAL_VERSIONS} where user_id = ? and table_name = 'notebooks' and row_id = 'remote-parent' and server_version = 17",
            arrayOf("q01-user"),
        ).use { it.moveToFirst() })
        assertEquals("Remote", repo.helper.readableDatabase.rawQuery("select title from notebooks where id = 'remote-parent'", null).use { it.moveToFirst(); it.getString(0) })
    }

    private fun dbHasNotebook(id: String): Boolean =
        repo.helper.readableDatabase.rawQuery("select 1 from notebooks where id = ?", arrayOf(id)).use { it.moveToFirst() }
}
