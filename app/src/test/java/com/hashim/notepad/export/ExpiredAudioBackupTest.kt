package com.hashim.notepad.export

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class ExpiredAudioBackupTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private val recording = "retired-recording"
    private val asset = UUID.nameUUIDFromBytes("notepad-audio:$recording:0".toByteArray()).toString()
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("expiry-test.db")
        repo = NotePadRepository(context, "expiry-test.db")
    }
    private fun values(vararg fields: Pair<String, Any>) = ContentValues().apply {
        fields.forEach { (key, value) -> when (value) {
            is String -> put(key, value); is Int -> put(key, value); is Long -> put(key, value)
            else -> error("Unexpected fixture type")
        } }
    }
    private suspend fun seed(expired: Boolean): String {
        val notebook = repo.createNotebook("Retained notes", null)
        repo.addPage(notebook, PageKind.BLANK)
        val db = repo.helper.writableDatabase
        val missing = File(context.filesDir, "assets/$asset.m4a").apply { delete() }
        val assetRow = values("id" to asset, "kind" to "audio", "local_path" to missing.absolutePath,
            "storage_key" to "owner/removed", "byte_size" to 1L, "sha256" to "unused", "created_at" to 100L)
        if (expired) assetRow.put("audio_removed_at", 200L)
        db.insertOrThrow("assets", null, assetRow)
        db.insertOrThrow("recordings", null, values("id" to recording, "notebook_id" to notebook, "title" to "Old lecture",
            "started_at" to 100L, "duration_ms" to 30000L, "segments" to "[\"assets#$asset\"]",
            "deleted" to if (expired) 1 else 0, "active" to 0, "updated_at" to 200L))
        db.insertOrThrow("audio_markers", null, values("id" to "kept-metadata", "recording_id" to recording, "t_ms" to 1L, "kind" to "bookmark"))
        return notebook
    }
    @Test fun expiredCloudAudioKeepsMetadataButExplicitlyDeclaresAbsentBytes() = runBlocking {
        val notebook = seed(true)
        val out = ByteArrayOutputStream()
        BundleCodec(context, repo).export(notebook, out)
        val entries = mutableMapOf<String, JSONObject>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "manifest.json" || entry.name == "notebook.json") entries[entry.name] = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                entry = zip.nextEntry
            }
        }
        assertEquals(recording, entries.getValue("manifest.json").getJSONArray("expired_audio_ids").getString(0))
        val tables = entries.getValue("notebook.json").getJSONObject("tables")
        assertEquals("[]", tables.getJSONArray("recordings").getJSONObject(0).getString("segments"))
        assertEquals(1, tables.getJSONArray("audio_markers").length())
        repo.helper.writableDatabase.delete("notebooks", "id = ?", arrayOf(notebook))
        assertEquals(notebook, BundleCodec(context, repo).import(ByteArrayInputStream(out.toByteArray())))
        assertEquals(1L, repo.helper.readableDatabase.rawQuery("select count(*) from audio_markers", null).use { it.moveToFirst(); it.getLong(0) })
        Unit
    }
    @Test fun missingRetainedAudioStillRefusesToClaimACompleteBackup() = runBlocking {
        val notebook = seed(false)
        assertTrue(runCatching { BundleCodec(context, repo).export(notebook, ByteArrayOutputStream()) }.isFailure)
        assertEquals(1L, repo.helper.readableDatabase.rawQuery("select count(*) from notebooks where id = ?", arrayOf(notebook)).use { it.moveToFirst(); it.getLong(0) })
        Unit
    }
    @Test fun restoringRetainedLocalAudioGetsANewUploadGeneration() = runBlocking {
        seed(true)
        File(context.filesDir, "assets/$asset.m4a").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
        repo.setAudioRecordingDeleted(recording, false)
        repo.helper.readableDatabase.rawQuery("select storage_key,audio_removed_at,audio_generation from assets where id = ?", arrayOf(asset)).use {
            assertTrue(it.moveToFirst()); assertTrue(it.isNull(0)); assertTrue(it.isNull(1)); assertTrue(it.getLong(2) > 0)
        }
        Unit
    }
}
