package com.hashim.notepad.sync

import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.export.RegistryExportSourceProtector
import com.hashim.notepad.pdf.ImportOwnership
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ05SyncExportSourceLifetimeTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var authSecrets: JceProtectedSecretStore
    private val databaseName = "review-q05-sync-source.db"
    private val files = ArrayList<File>()

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE).edit().clear().commit()
        authSecrets = JceProtectedSecretStore(
            context.getSharedPreferences("q05-captured-protected-session", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
            ByteArray(32) { (it + 41).toByte() },
        )
        authSecrets.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject().put("user_id", "fixture-user").put("email", "fixture@example.com")
                .put("access_token", "fixture-token").put("refresh_token", "fixture-refresh")
                .put("expires_at", System.currentTimeMillis() + 3_600_000)
                .toString().toByteArray(Charsets.UTF_8),
        )
        context.deleteDatabase(databaseName)
        repo = NotePadRepository(context, databaseName)
    }

    @After fun cleanup() {
        repo.helper.close()
        context.deleteDatabase(databaseName)
        files.forEach { it.delete() }
    }

    @Test fun sameIdSyncMaterializationCannotReplaceProtectedSnapshotBytes() = runBlocking {
        val id = UUID.randomUUID().toString()
        val oldBytes = "old snapshot source bytes".toByteArray()
        val newBytes = "new remote source revision with different bytes".toByteArray()
        val directory = File(context.filesDir, "assets").apply { mkdirs() }
        val oldFile = File(directory, "$id.pdf").also { it.writeBytes(oldBytes); files += it }
        repo.helper.writableDatabase.insertOrThrow("assets", null, ContentValues().apply {
            put("id", id); put("kind", "pdf"); put("local_path", oldFile.absolutePath)
            put("storage_key", "fixture/old"); put("byte_size", oldBytes.size); put("sha256", hash(oldBytes))
            put("created_at", 1L)
        })
        val notebook = repo.createNotebook("source lifetime", null)
        repo.addPage(notebook, PageKind.PDF, assetId = id, pdfPageIndex = 0)
        val snapshot = repo.pdfExportSnapshot(notebook)
        val capturedPath = snapshot.pages.single().sourceAsset!!.localPath
        val remote = JSONObject().apply {
            put("id", id); put("kind", "pdf"); put("storage_key", "fixture/new")
            put("byte_size", newBytes.size); put("sha256", hash(newBytes)); put("page_count", 1)
            put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2099-01-01T00:00:00Z")
            put("user_id", "fixture-user")
        }
        val key = ByteArray(32) { it.toByte() }
        var downloads = 0
        val server = VersionedSyncTestServer("fixture-user")
        server.seed("assets", remote, 12)
        server.beforeRequest = { method, path, _ ->
            assertEquals("GET", method)
            assertTrue(path.startsWith("/rest/v1/assets?"))
        }
        val transport = server
        val engine = SyncEngine(context, repo, AuthManager(context, authSecrets), { key }, transport,
            assetDownload = { _, _, target ->
                downloads++
                target.writeBytes(Crypto.encrypt(key, newBytes))
                HttpResponse(200, ByteArray(0))
            },
        )
        var newPath: String? = null
        RegistryExportSourceProtector(context).withProtectedSources(setOf(capturedPath)) {
            // The compatibility pull overload is intentionally kept four-argument; initialize
            // lazy owner-scoped convergence state through the legitimate public API first.
            engine.pendingConflicts("fixture-user")
            val pull = SyncEngine::class.java.getDeclaredMethod("pull", String::class.java, String::class.java, String::class.java, ByteArray::class.java).apply { isAccessible = true }
            assertEquals(1, pull.invoke(engine, "assets", "fixture-token", "fixture-user", key))
            assertArrayEquals("export must still read its captured source bytes", oldBytes, File(capturedPath).readBytes())
            val asset = repo.asset(id)!!
            newPath = asset.localPath
            files += File(asset.localPath)
            assertNotEquals("changed bytes need a new immutable pathname", capturedPath, asset.localPath)
            assertArrayEquals(newBytes, File(asset.localPath).readBytes())
            assertEquals(hash(newBytes), asset.sha256)
            assertEquals("preparation plus apply must reuse one verified download", 1, downloads)
            ImportOwnership.cleanOrphans(context) { setOf(asset.localPath) }
            assertTrue("export lease keeps the now-unreferenced old revision alive", oldFile.exists())
        }
        ImportOwnership.cleanOrphans(context) { setOf(newPath!!) }
        assertTrue("new committed source remains durable", File(newPath!!).exists())
        assertArrayEquals(newBytes, File(newPath!!).readBytes())
    }

    private fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
