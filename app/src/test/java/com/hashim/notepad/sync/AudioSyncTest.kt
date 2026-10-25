package com.hashim.notepad.sync

import android.content.Context
import android.database.DatabaseUtils
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.WorkManagerTestInitHelper
import com.hashim.notepad.audio.AudioRecordingQuality
import com.hashim.notepad.data.NotePadDb
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class AudioSyncTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var authSecrets: JceProtectedSecretStore
    private val key = Random(11).nextBytes(32)
    private val fixtureUser = "audio-fixture-user"

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE).edit().clear().commit()
        authSecrets = JceProtectedSecretStore(
            context.getSharedPreferences("audio-captured-protected-session", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
            ByteArray(32) { (it + 53).toByte() },
        )
        authSecrets.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject().put("user_id", fixtureUser).put("email", "audio@example.test")
                .put("access_token", "audio-token").put("refresh_token", "audio-refresh")
                .put("expires_at", System.currentTimeMillis() + 3_600_000)
                .toString().toByteArray(Charsets.UTF_8),
        )
        NotePadRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        context.deleteDatabase("notepad.db")
        repo = NotePadRepository.get(context)
    }

    private fun engine() = SyncEngine(context, repo, AuthManager(context, authSecrets)) { key }
    private fun base(id: String, updated: String) = JSONObject().apply {
        put("id", id); put("updated_at", updated)
    }

    private fun recording(id: String, notebook: String, updated: String = "2026-01-01T00:00:01Z") = base(id, updated).apply {
        put("notebook_id", notebook)
        put("title_enc", SyncEngine.hex(Crypto.encryptText(key, "Lecture")))
        put("started_at", "2026-01-01T00:00:00Z")
        put("duration_ms", 1200); put("active", false); put("deleted", false)
    }

    @Test fun recordingAndChildrenRoundTripAndMissingOptionalFieldsAreSafe() = runBlocking {
        val notebook = repo.createNotebook("Notebook", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        val recordingId = "11111111-1111-1111-1111-111111111111"
        assertTrue(engine().applyRemote("recordings", recording(recordingId, notebook), key, "token"))
        val timestamp = base("ink:$recordingId:$page:stroke:s1", "2026-01-01T00:00:02Z").apply {
            put("recording_id", recordingId); put("page_id", page); put("item_kind", "stroke"); put("item_key", "s1"); put("t_ms", 50)
        }
        assertTrue(engine().applyRemote("ink_timestamps", timestamp, key, "token"))
        val marker = base("22222222-2222-2222-2222-222222222222", "2026-01-01T00:00:03Z").apply {
            put("recording_id", recordingId); put("kind", "bookmark"); put("t_ms", 80)
        }
        assertTrue(engine().applyRemote("audio_markers", marker, key, "token"))
        assertEquals(1, repo.inkTimestamps(recordingId).size)
        assertEquals(1, repo.audioMarkers(recordingId).size)

        // Optional title/asset fields may be absent on older server rows; the codec supplies safe defaults.
        val minimal = base("33333333-3333-3333-3333-333333333333", "2026-01-01T00:00:04Z").apply {
            put("notebook_id", notebook); put("started_at", "2026-01-01T00:00:00Z")
        }
        assertTrue(engine().applyRemote("recordings", minimal, key, "token"))
        assertEquals(2L, DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "recordings"))
    }

    @Test fun splitPairAndChildDeletesAreApplied() = runBlocking {
        val left = repo.createNotebook("Left", null)
        val right = repo.createNotebook("Right", null)
        val pair = base("44444444-4444-4444-4444-444444444444", "2026-01-01T00:00:01Z").apply {
            put("left_notebook_id", left); put("right_notebook_id", right)
        }
        assertTrue(engine().applyRemote("split_pairs", pair, key, "token"))
        assertEquals(1L, DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "split_pairs"))
        assertTrue(engine().applyRemote("split_pairs", JSONObject(pair.toString()).put("deleted", true).put("updated_at", "2026-01-01T00:00:02Z"), key, "token"))
        assertEquals(0L, DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "split_pairs", "deleted = 0"))
        assertEquals(1L, DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "split_pairs", "deleted = 1"))
        assertFalse(engine().applyRemote("split_pairs", pair, key, "token"))
        assertEquals(null, repo.splitPair(left))
        assertEquals(null, repo.splitPair(right))
    }

    @Test fun concurrentPageEditsUseDocumentedLastWriterWinsRules() = runBlocking {
        val notebook = repo.createNotebook("Notebook", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        val stroke = fun(id: String, updated: String, data: String) = base(id, updated).apply {
            put("page_id", page); put("layer", 0); put("revision", 1); put("stroke_count", 1)
            put("data_enc", SyncEngine.hex(Crypto.encrypt(key, data.toByteArray())))
        }
        engine().applyRemote("stroke_batches", stroke("55555555-5555-5555-5555-555555555555", "2026-01-01T00:00:01Z", "device-a"), key, "token")
        engine().applyRemote("stroke_batches", stroke("66666666-6666-6666-6666-666666666666", "2026-01-01T00:00:02Z", "device-b"), key, "token")
        val strokeData = repo.helper.readableDatabase.rawQuery("select data from stroke_batches where page_id = ?", arrayOf(page)).use { c -> c.moveToFirst(); String(c.getBlob(0)) }
        assertEquals("device-b", strokeData)

        fun block(id: String, updated: String, text: String) = base(id, updated).apply {
            put("page_id", page); put("x_pt", 1); put("y_pt", 2); put("w_pt", 100); put("direction", "auto")
            put("content_enc", SyncEngine.hex(Crypto.encryptText(key, text)))
        }
        engine().applyRemote("text_blocks", block("77777777-7777-7777-7777-777777777777", "2026-01-01T00:00:01Z", "A"), key, "token")
        engine().applyRemote("text_blocks", block("88888888-8888-8888-8888-888888888888", "2026-01-01T00:00:01Z", "B"), key, "token")
        assertEquals(2L, DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "text_blocks"))
        assertFalse(engine().applyRemote("ocr_words", JSONObject().put("page_id", page), key, "token"))
    }

    @Test fun cursorUsesCompositeIdsForNewTables() {
        val cursor = SyncCursorCodec.decode(SyncCursorCodec.encode(SyncCursor("2026-01-01T00:00:00Z", "audio-id")))
        assertEquals("audio-id", cursor.id)
        assertTrue(SyncCursorCodec.postgrestWhere(cursor).contains("id.gt"))
        assertTrue(SyncEngine.TABLES.indexOf("recordings") < SyncEngine.TABLES.indexOf("audio_markers"))
        assertTrue(SyncEngine.TABLES.indexOf("pages") < SyncEngine.TABLES.indexOf("recordings"))
    }

    @Test fun threeHourRecordingUses360SmallObjectsAndDoesNotRequeueUploadedAssets() = runBlocking<Unit> {
        val notebook = repo.createNotebook("Long lecture", null)
        val id = UUID.randomUUID().toString()
        repo.createAudioRecording(id, notebook, "Three hours")
        val directory = File(context.filesDir, "audio/$id").apply { mkdirs() }
        val segmentBytes = AudioRecordingQuality.SPEECH.estimatedBytes(30_000L).toInt()
        val names = (0 until 360).map { i ->
            "segment-%04d.m4a".format(i).also { File(directory, it).writeBytes(ByteArray(segmentBytes) { 7 }) }
        }
        val segments = JSONArray(names).toString()
        val db = repo.helper.writableDatabase
        db.execSQL("update recordings set segments = ?, duration_ms = ?, active = 0 where id = ?",
            arrayOf<Any>(segments, 10_800_000L, id))
        val sync = engine()
        sync.ensureAudioAssets()
        assertEquals(360L, DatabaseUtils.queryNumEntries(db, "assets", "kind = 'audio'"))
        assertEquals(360L, DatabaseUtils.queryNumEntries(db, "outbox", "table_name = 'assets'"))
        db.rawQuery("select sum(byte_size), max(byte_size), min(local_path) from assets where kind = 'audio'", null).use { c ->
            c.moveToFirst()
            assertTrue(c.getLong(0) > 50_000_000L)
            assertTrue(Crypto.encryptedSize(c.getLong(1)) < 500_000L)
            assertTrue(c.getString(2).startsWith(directory.absolutePath))
        }
        // Simulate completed uploads without making network requests or touching real Supabase objects.
        db.execSQL("update assets set storage_key = 'test-user/' || id where kind = 'audio'")
        val generatedAssetOutboxIds = db.rawQuery("select row_id from outbox where table_name = 'assets'", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        generatedAssetOutboxIds.forEach { assetId ->
            db.delete("outbox", "table_name = ? and row_id = ?", arrayOf("assets", assetId))
        }
        sync.ensureAudioAssets()
        assertEquals(0L, DatabaseUtils.queryNumEntries(db, "outbox", "table_name = 'assets'"))
        val encoded = sync.encodeRow("recordings", mapOf("id" to id, "notebook_id" to notebook,
            "title" to "Three hours", "segments" to segments), "test-user", key, "unused")
        val ids = JSONArray(Crypto.decryptText(key, SyncEngine.unhex(encoded.getString("asset_ids_enc"))))
        assertEquals(360, ids.length())
        for (i in 0 until 360) assertEquals(UUID.nameUUIDFromBytes("notepad-audio:$id:$i".toByteArray()).toString(), ids.getString(i))
        directory.deleteRecursively()
    }

    @Test fun missingOrChangedAudioFileCannotBeAcknowledgedAsUploaded() = runBlocking<Unit> {
        val notebook = repo.createNotebook("Lecture", null)
        val id = UUID.randomUUID().toString()
        repo.createAudioRecording(id, notebook, "Lecture")
        repo.appendAudioSegment(id, "segment-0000.m4a", 30_000)
        val sync = engine()
        sync.ensureAudioAssets()
        assertEquals(0L, DatabaseUtils.queryNumEntries(repo.helper.writableDatabase, "assets"))
        val row = mapOf("id" to id, "notebook_id" to notebook, "title" to "Lecture",
            "segments" to JSONArray(listOf("segment-0000.m4a")).toString())
        assertThrows(IOException::class.java) { sync.encodeRow("recordings", row, "user", key, "unused") }
        assertThrows(IOException::class.java) {
            sync.encodeRow("assets", mapOf("id" to "missing", "kind" to "audio",
                "local_path" to File(context.filesDir, "missing.audio").absolutePath), "user", key, "unused")
        }
        val directory = File(context.filesDir, "audio/$id").apply { mkdirs() }
        val file = File(directory, "segment-0000.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertThrows(IOException::class.java) {
            sync.encodeRow("assets", mapOf("id" to "changed", "kind" to "audio", "local_path" to file.absolutePath,
                "byte_size" to 99L), "user", key, "unused")
        }
        directory.deleteRecursively()
    }

    @Test fun missingRemoteSegmentDoesNotCompressTheManifestOrReplaceExistingData() = runBlocking {
        val notebook = repo.createNotebook("Lecture", null)
        val id = UUID.randomUUID().toString()
        repo.createAudioRecording(id, notebook, "Local", startedAt = 1)
        repo.helper.writableDatabase.execSQL("update recordings set segments = ?, updated_at = 1 where id = ?",
            arrayOf("[\"original.m4a\"]", id))
        val sync = engine()
        // The local recording is an acknowledged baseline; do not let its intentional fixture
        // outbox conflict short-circuit the real missing-segment guard.
        acknowledgeAlreadySyncedFixture(sync, repo, fixtureUser, "recordings", id, serverVersion = 0L)
        val remote = recording(id, notebook).put("asset_ids_enc", SyncEngine.hex(Crypto.encryptText(key, "[\"missing\"]")))
        assertThrows(IOException::class.java) { sync.applyRemote("recordings", remote, key, "unused") }
        repo.helper.readableDatabase.rawQuery("select segments from recordings where id = ?", arrayOf(id)).use { c ->
            c.moveToFirst(); assertEquals("[\"original.m4a\"]", c.getString(0))
        }
    }

    @Test fun cachedAssetNeedsMatchingSizeAndHashNotJustAnExistingDatabaseRow() {
        val file = File(context.filesDir, "audio-cache-test").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        val metadata = JSONObject().put("byte_size", 4).put("sha256", hash)
        val sync = engine()
        assertTrue(sync.assetFileMatches(file, metadata))
        file.writeBytes(byteArrayOf(9, 9, 9, 9))
        assertFalse(sync.assetFileMatches(file, metadata))
        file.writeBytes(byteArrayOf(1, 2))
        assertFalse(sync.assetFileMatches(file, metadata))
        file.delete()
        assertFalse(sync.assetFileMatches(file, metadata))
    }
}
