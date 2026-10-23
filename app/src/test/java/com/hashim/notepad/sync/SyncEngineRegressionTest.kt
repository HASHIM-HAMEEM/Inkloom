package com.hashim.notepad.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class SyncEngineRegressionTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private val key = Random(71).nextBytes(32)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE).edit().clear().commit()
        NotePadRepository::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            set(null, null)
        }
        context.deleteDatabase("notepad.db")
        repo = NotePadRepository.get(context)
        context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE).edit()
            .putString("uid", "test-user")
            .putString("email", "test@example.com")
            .putString("access", "test-token")
            .putString("refresh", "test-refresh")
            .putLong("exp", System.currentTimeMillis() + 3_600_000)
            .commit()
    }

    private fun emptyServer(onRequest: (String, String, String?) -> Unit = { _, _, _ -> }): SyncJsonTransport =
        SyncJsonTransport { method, path, _, body, _ ->
            onRequest(method, path, body)
            when (method) {
                "GET" -> HttpResponse(200, "[]".toByteArray())
                "DELETE" -> HttpResponse(204, ByteArray(0))
                else -> HttpResponse(201, "[]".toByteArray())
            }
        }

    @Test
    fun mutationCommittedWhilePostRunsRemainsQueued() = runBlocking {
        val notebook = repo.createNotebook("sync", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        repo.saveStrokes(page, byteArrayOf(1, 2), 1)
        val db = repo.helper.writableDatabase
        val mutated = AtomicBoolean(false)
        val old = byteArrayOf(1, 2)
        val newer = byteArrayOf(9, 8, 7)
        val transport = emptyServer { method, path, _ ->
            if (method == "POST" && path.startsWith("/rest/v1/stroke_batches") && mutated.compareAndSet(false, true)) {
                db.execSQL("update stroke_batches set data = ?, stroke_count = ?, revision = revision + 1, updated_at = ? where page_id = ?", arrayOf(newer, newer.size, 9_999L, page))
                db.execSQL("insert or ignore into outbox(table_name, row_id) values ('stroke_batches', ?)", arrayOf(page))
            }
        }

        SyncEngine(context, repo, AuthManager(context), { key }, transport).sync()

        assertTrue(mutated.get())
        assertArrayEquals(newer, repo.loadStrokes(page))
        assertTrue(db.rawQuery("select 1 from outbox where table_name = 'stroke_batches' and row_id = ?", arrayOf(page)).use { it.moveToFirst() })
        assertFalse(old.contentEquals(newer))
    }

    @Test
    fun inkTimestampUsesCompositeLocalKeyForPushAndDelete() = runBlocking {
        val notebook = repo.createNotebook("audio", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        val recording = "recording-1"
        repo.createAudioRecording(recording, notebook, "Lecture", startedAt = 1000L)
        repo.addInkTimestamp(recording, page, "stroke", "stroke-1", 1200L)
        val db = repo.helper.writableDatabase
        // Simulate an older queued row; the sync start normalization must migrate it to the remote id.
        db.execSQL("insert or ignore into outbox(table_name, row_id) values ('ink_timestamps', ?)", arrayOf("$recording:$page:stroke:stroke-1"))
        var pushed: JSONObject? = null
        val transport = emptyServer { method, path, body ->
            if (method == "POST" && path.startsWith("/rest/v1/ink_timestamps")) pushed = JSONArray(body ?: "[]").getJSONObject(0)
        }

        SyncEngine(context, repo, AuthManager(context), { key }, transport).sync()

        val expectedId = "ink:$recording:$page:stroke:stroke-1"
        assertEquals(expectedId, pushed?.getString("id"))
        assertEquals(1200L, pushed?.getLong("t_ms"))
        assertFalse(db.rawQuery("select 1 from outbox where table_name = 'ink_timestamps'", null).use { it.moveToFirst() })

        val deleted = JSONObject().apply {
            put("id", expectedId)
            put("recording_id", recording)
            put("page_id", page)
            put("item_kind", "stroke")
            put("item_key", "stroke-1")
            put("deleted", true)
            put("updated_at", "2026-01-01T00:00:00Z")
        }
        SyncEngine(context, repo, AuthManager(context), { key }, transport).applyRemote("ink_timestamps", deleted, key, "token")
        assertFalse(db.rawQuery("select 1 from ink_timestamps where recording_id = ? and page_id = ?", arrayOf(recording, page)).use { it.moveToFirst() })
        assertFalse(db.rawQuery("select 1 from outbox where table_name = 'ink_timestamps' and row_id = ?", arrayOf(expectedId)).use { it.moveToFirst() })
    }

    @Test
    fun remoteStrokeReplacementPreservesExactLosingLayerCheckpoint() = runBlocking {
        val notebook = repo.createNotebook("layers", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        val localLayerOne = byteArrayOf(3, 4, 5)
        val independentLayerTwo = byteArrayOf(7, 8)
        repo.saveStrokes(page, localLayerOne, localLayerOne.size, layer = 1)
        repo.saveStrokes(page, independentLayerTwo, independentLayerTwo.size, layer = 2)
        val remote = JSONObject().apply {
            put("id", "remote-layer-one")
            put("page_id", page)
            put("layer", 1)
            put("revision", 4)
            put("stroke_count", 1)
            put("data_enc", SyncEngine.hex(Crypto.encrypt(key, byteArrayOf(6, 6, 6, 6))))
            put("updated_at", "2099-01-01T00:00:00Z")
        }

        SyncEngine(context, repo, AuthManager(context), { key }).applyRemote("stroke_batches", remote, key, "token")

        assertArrayEquals(byteArrayOf(6, 6, 6, 6), repo.loadStrokes(page, layer = 1))
        assertArrayEquals(independentLayerTwo, repo.loadStrokes(page, layer = 2))
        assertTrue(InkHistoryStore(repo).revisions(page, 20).any {
            it.layer == 1 && it.source == "remote-overwrite" && it.data.contentEquals(localLayerOne)
        })
    }
    @Test
    fun lateCommittedHistoryIsDiscoveredAndKnownCiphertextIsNotDownloadedAgain() = runBlocking {
        val notebook = repo.createNotebook("history scan", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        fun row(id: String, date: String, byte: Byte) = JSONObject().apply {
            put("id", id); put("page_id", page); put("layer", 0); put("revision", 1); put("stroke_count", 1)
            put("captured_at", date); put("source_updated_at", date); put("source", "server-overwrite")
            put("data_enc", SyncEngine.hex(Crypto.encrypt(key, byteArrayOf(byte))))
        }
        val newer = row("history-newer", "2026-01-02T00:00:00Z", 2)
        val late = row("history-late", "2026-01-01T00:00:00Z", 1)
        var includeLate = false
        val fetched = mutableListOf<String>()
        val transport = SyncJsonTransport { method, path, _, _, _ ->
            val output = when {
                path.startsWith("/rest/v1/ink_history?select=id,captured_at") -> JSONArray().apply {
                    if (includeLate) put(JSONObject().put("id", "history-late").put("captured_at", late.getString("captured_at")))
                    put(JSONObject().put("id", "history-newer").put("captured_at", newer.getString("captured_at")))
                }.toString()
                path.startsWith("/rest/v1/ink_history?") -> JSONArray().apply {
                    if (path.contains("history-late")) { put(late); fetched += "late" }
                    if (path.contains("history-newer")) { put(newer); fetched += "newer" }
                }.toString()
                method == "GET" -> "[]"
                else -> ""
            }
            HttpResponse(200, output.toByteArray())
        }
        val engine = SyncEngine(context, repo, AuthManager(context), { key }, transport)
        engine.sync()
        includeLate = true
        engine.sync()
        assertEquals(listOf("newer", "late"), fetched)
        assertEquals(2, InkHistoryStore(repo).revisions(page).size)
        Unit
    }

}
