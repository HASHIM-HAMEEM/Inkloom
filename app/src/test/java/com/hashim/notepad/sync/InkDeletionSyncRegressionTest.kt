package com.hashim.notepad.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class InkDeletionSyncRegressionTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var authSecrets: JceProtectedSecretStore
    private lateinit var auth: AuthManager
    private val key = ByteArray(32) { (it + 11).toByte() }
    private val user = "delete-regression-user"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val suffix = UUID.randomUUID().toString()
        authSecrets = JceProtectedSecretStore(
            context.getSharedPreferences("ink-delete-$suffix", Context.MODE_PRIVATE),
            ByteArray(32) { (it + 41).toByte() },
        )
        authSecrets.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject().put("user_id", user).put("email", "$user@example.test")
                .put("access_token", "delete-token").put("refresh_token", "delete-refresh")
                .put("expires_at", System.currentTimeMillis() + 3_600_000).toString().toByteArray(),
        )
        auth = AuthManager(context, authSecrets)
        repo = NotePadRepository(context, "ink-delete-$suffix.db")
    }

    @After
    fun tearDown() {
        repo.helper.close()
    }

    @Test
    fun acknowledgedDeletePublishesEveryLayerIdentityAndCleansOnlyAfterAck() = runBlocking {
        val page = pageWithLayers()
        val db = repo.helper.writableDatabase
        val identities = db.rawQuery("select id from stroke_batches where page_id = ? order by layer", arrayOf(page)).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        val server = VersionedSyncTestServer(user)
        val engine = SyncEngine(context, repo, auth, { key }, server)
        engine.sync()
        repo.deletePage(page)
        assertEquals(identities.size.toLong(), count("stroke_delete_tombstones"))
        assertEquals(0L, count("stroke_batches"))
        engine.sync()
        identities.forEach { id ->
            val remote = server.row("stroke_batches", id)
            assertNotNull(remote)
            assertTrue(remote!!.has("deleted_at") && !remote.isNull("deleted_at"))
        }
        assertEquals(0L, count("stroke_delete_tombstones"))
        assertFalse(db.rawQuery("select 1 from outbox where table_name = 'stroke_batches' and row_id = ?", arrayOf(page)).use { it.moveToFirst() })
        assertFalse(db.rawQuery("select 1 from stroke_batches where page_id = ?", arrayOf(page)).use { it.moveToFirst() })
    }

    @Test
    fun failedRpcRetainsDeleteRowsAndRetryPublishesThenCleansThem() = runBlocking {
        val page = pageWithLayers()
        val server = VersionedSyncTestServer(user)
        val baseline = SyncEngine(context, repo, auth, { key }, server)
        baseline.sync()
        repo.deletePage(page)
        var fail = true
        val transport = SyncJsonTransport { method, path, token, body, headers ->
            if (fail && method == "POST" && path == SyncConvergence.RPC &&
                JSONObject(body ?: "{}").optString("p_table") == "stroke_batches") {
                throw IOException("deliberate deletion RPC failure")
            }
            server.json(method, path, token, body, headers)
        }
        val retrying = SyncEngine(context, repo, auth, { key }, transport)
        runCatching { retrying.sync() }.onSuccess { error("failed deletion RPC unexpectedly succeeded") }
        assertTrue(repo.helper.readableDatabase.rawQuery("select 1 from outbox where table_name = 'stroke_batches' and row_id = ?", arrayOf(page)).use { it.moveToFirst() })
        assertTrue(count("stroke_delete_tombstones") > 0)
        fail = false
        retrying.sync()
        assertEquals(0L, count("stroke_delete_tombstones"))
    }

    @Test
    fun newerRemoteVersionConflictsWithoutRepullingLiveInkOrDroppingDeleteRetry() = runBlocking {
        val page = pageWithLayers()
        val server = VersionedSyncTestServer(user)
        val engine = SyncEngine(context, repo, auth, { key }, server)
        engine.sync()
        val id = repo.helper.readableDatabase.rawQuery("select id from stroke_batches where page_id = ? and layer = 0", arrayOf(page)).use { it.moveToFirst(); it.getString(0) }
        repo.deletePage(page)
        var delayed = false
        server.beforeRequest = { method, path, body ->
            if (!delayed && method == "POST" && path == SyncConvergence.RPC &&
                JSONObject(body ?: "{}").optString("p_table") == "stroke_batches" &&
                !JSONObject(body ?: "{}").getJSONObject("p_payload").isNull("deleted_at")) {
                delayed = true
                val newer = server.row("stroke_batches", id)!!.put("deleted_at", JSONObject.NULL).put("updated_at", "2099-01-01T00:00:00Z")
                server.seed("stroke_batches", newer, syncVersion = newer.getLong("sync_version") + 1)
            }
        }
        engine.sync()
        assertTrue(repo.helper.readableDatabase.rawQuery("select 1 from outbox where table_name = 'stroke_batches' and row_id = ?", arrayOf(page)).use { it.moveToFirst() })
        assertTrue(count("stroke_delete_tombstones") > 0)
        assertFalse(repo.helper.readableDatabase.rawQuery("select 1 from stroke_batches where page_id = ?", arrayOf(page)).use { it.moveToFirst() })
        assertTrue(engine.pendingConflicts(user).any { it.tableName == "stroke_batches" && it.rowId == page })
    }

    @Test
    fun keepLocalUsesReviewedVersionOnlyForStaleLayerAndLastServerVersionForOtherLayers() = runBlocking {
        val fixture = acknowledgedThreeLayerDelete()
        val staleId = fixture.idsByLayer.getValue(2)
        var injected = false
        fixture.server.beforeRequest = { method, path, body ->
            if (!injected && method == "POST" && path == SyncConvergence.RPC) {
                val request = JSONObject(body ?: "{}")
                val payload = request.optJSONObject("p_payload")
                if (request.optString("p_table") == "stroke_batches" && payload?.optString("id") == staleId) {
                    injected = true
                    val newer = fixture.server.row("stroke_batches", staleId)!!
                        .put("deleted_at", JSONObject.NULL)
                        .put("updated_at", "2099-02-01T00:00:00Z")
                    fixture.server.seed("stroke_batches", newer, newer.getLong("sync_version") + 1L)
                }
            }
        }

        fixture.engine.sync()
        assertTrue(injected)
        val conflict = fixture.engine.pendingConflicts(user).single { it.rowId == fixture.page }
        val storedCandidate = repo.helper.readableDatabase.rawQuery(
            "select candidate_id from ${SyncConvergence.LOCAL_CONFLICTS} where user_id=? and table_name='stroke_batches' and row_id=?",
            arrayOf(user, fixture.page),
        ).use { cursor -> check(cursor.moveToFirst()); cursor.getString(0) }
        assertEquals(staleId, storedCandidate)
        val expectedVersions = fixture.idsByLayer.values.associateWith { id ->
            if (id == staleId) conflict.remoteVersion else fixture.server.row("stroke_batches", id)!!.getLong("sync_version")
        }

        val choiceStart = fixture.server.requests.size
        fixture.engine.keepLocal("stroke_batches", fixture.page, conflict.remoteVersion, conflict.localFingerprint)

        val choiceRequests = fixture.server.requests.drop(choiceStart)
            .filter { it.first == "POST" && it.second == SyncConvergence.RPC }
            .map { JSONObject(it.third ?: "{}").let { body -> body.getJSONObject("p_payload") to body } }
            .filter { it.first.optString("id") in fixture.idsByLayer.values }
        assertEquals(fixture.idsByLayer.size, choiceRequests.size)
        val expectedById = choiceRequests.associate { (payload, body) ->
            payload.getString("id") to body.getLong("p_expected_version")
        }
        assertEquals(conflict.remoteVersion, expectedById.getValue(staleId))
        fixture.idsByLayer.values.filter { it != staleId }.forEach { id ->
            assertEquals(expectedVersions.getValue(id), expectedById.getValue(id))
        }

        fixture.idsByLayer.values.forEach { id ->
            val remote = fixture.server.row("stroke_batches", id)
            assertNotNull(remote)
            assertFalse(remote!!.isNull("deleted_at"))
        }
        assertEquals(0L, count("stroke_delete_tombstones"))
        assertEquals(pendingQueueDescription(), 0, fixture.engine.pendingCount())
        assertTrue(fixture.engine.pendingConflicts(user).none { it.rowId == fixture.page })
    }

    @Test
    fun useCloudRetainsOneLiveLayerAndPublishesOnlyUnrelatedDeletes() = runBlocking {
        val fixture = acknowledgedThreeLayerDelete()
        val staleId = fixture.idsByLayer.getValue(2)
        val retainedBytes = byteArrayOf(90, 91, 92, 93)
        var injected = false
        fixture.server.beforeRequest = { method, path, body ->
            if (!injected && method == "POST" && path == SyncConvergence.RPC) {
                val request = JSONObject(body ?: "{}")
                val payload = request.optJSONObject("p_payload")
                if (request.optString("p_table") == "stroke_batches" && payload?.optString("id") == staleId) {
                    injected = true
                    val newer = fixture.server.row("stroke_batches", staleId)!!
                        .put("data_enc", SyncEngine.hex(Crypto.encrypt(key, retainedBytes)))
                        .put("stroke_count", retainedBytes.size)
                        .put("revision", 99)
                        .put("deleted_at", JSONObject.NULL)
                        .put("updated_at", "2099-03-01T00:00:00Z")
                    fixture.server.seed("stroke_batches", newer, newer.getLong("sync_version") + 1L)
                }
            }
        }

        fixture.engine.sync()
        assertTrue(injected)
        val conflict = fixture.engine.pendingConflicts(user).single { it.rowId == fixture.page }
        val choiceStart = fixture.server.requests.size
        fixture.engine.useCloud("stroke_batches", fixture.page, conflict.remoteVersion, conflict.localFingerprint)

        assertArrayEquals(retainedBytes, repo.loadStrokes(fixture.page, layer = 2))
        assertTrue(repo.helper.readableDatabase.rawQuery(
            "select 1 from stroke_delete_tombstones where id = ?", arrayOf(staleId),
        ).use { !it.moveToFirst() })

        // The retained live candidate must not be resurrected by its old local delete payload.
        val choiceAndRetry = fixture.server.requests.drop(choiceStart)
            .filter { it.first == "POST" && it.second == SyncConvergence.RPC }
            .map { JSONObject(it.third ?: "{}").getJSONObject("p_payload") }
        assertTrue(choiceAndRetry.none { it.optString("id") == staleId && !it.isNull("deleted_at") })
        assertTrue(count("stroke_delete_tombstones") > 0)
        assertTrue(fixture.engine.pendingCount() > 0)

        fixture.engine.sync()
        val allChoiceAndRetry = fixture.server.requests.drop(choiceStart)
            .filter { it.first == "POST" && it.second == SyncConvergence.RPC }
            .map { JSONObject(it.third ?: "{}").getJSONObject("p_payload") }
        assertTrue(allChoiceAndRetry.none { it.optString("id") == staleId && !it.isNull("deleted_at") })
        fixture.idsByLayer.values.filter { it != staleId }.forEach { id ->
            val remote = fixture.server.row("stroke_batches", id)
            assertNotNull(remote)
            assertFalse(remote!!.isNull("deleted_at"))
        }
        val retainedRemote = fixture.server.row("stroke_batches", staleId)
        assertNotNull(retainedRemote)
        assertTrue(retainedRemote!!.isNull("deleted_at"))
        assertArrayEquals(retainedBytes, Crypto.decrypt(key, SyncEngine.unhex(retainedRemote.getString("data_enc"))))
        assertEquals(0L, count("stroke_delete_tombstones"))
        assertEquals(pendingQueueDescription(), 0, fixture.engine.pendingCount())
        assertTrue(fixture.engine.pendingConflicts(user).none { it.rowId == fixture.page })
    }

    @Test
    fun acknowledgedDeleteDoesNotClearNewerTombstoneCommittedBeforeFinalCleanup() = runBlocking {
        val page = pageWithLayers()
        val db = repo.helper.writableDatabase
        val server = VersionedSyncTestServer(user)
        val engine = SyncEngine(context, repo, auth, { key }, server)
        engine.sync()
        repo.deletePage(page)
        val replacement = byteArrayOf(101, 102, 103)
        var hookRan = false
        val replacementId = db.rawQuery(
            "select id from stroke_delete_tombstones where page_id = ? and layer = 0", arrayOf(page),
        ).use { c -> assertTrue(c.moveToFirst()); c.getString(0) }
        server.afterRequest = { method, path, body, _ ->
            if (!hookRan && method == "POST" && path == SyncConvergence.RPC) {
                val request = JSONObject(body ?: "{}")
                val payload = request.optJSONObject("p_payload")
                if (request.optString("p_table") == "stroke_batches" && payload?.optString("id") == replacementId) {
                    engine.beforeFinalPushCleanup = {
                        if (!hookRan) {
                            hookRan = true
                            db.execSQL(
                                "update stroke_delete_tombstones set data = ?, stroke_count = ?, revision = revision + 1, updated_at = ? where page_id = ? and layer = 0",
                                arrayOf(replacement, replacement.size, 99_999L, page),
                            )
                            db.execSQL("insert or ignore into outbox(table_name, row_id) values ('stroke_batches', ?)", arrayOf(page))
                        }
                    }
                }
            }
        }

        engine.sync()

        assertTrue(hookRan)
        assertArrayEquals(replacement, db.rawQuery(
            "select data from stroke_delete_tombstones where page_id = ? and layer = 0", arrayOf(page),
        ).use { c -> assertTrue(c.moveToFirst()); c.getBlob(0) })
        assertTrue(db.rawQuery(
            "select 1 from outbox where table_name = 'stroke_batches' and row_id = ?", arrayOf(page),
        ).use { it.moveToFirst() })
        assertTrue(count("stroke_delete_tombstones") > 0)

        engine.sync()
        // The second sync acknowledges the newer payload and only then removes its local tombstone.
        val pushedReplacement = server.row("stroke_batches", replacementId)
        assertNotNull(pushedReplacement)
        assertArrayEquals(replacement, Crypto.decrypt(key, SyncEngine.unhex(pushedReplacement!!.getString("data_enc"))))
        assertEquals(0L, count("stroke_delete_tombstones"))
        assertEquals(pendingQueueDescription(), 0, engine.pendingCount())
    }

    @Test
    fun useCloudResolvesExistingNonStrokeConflictWithoutLeavingPermanentOutbox() = runBlocking {
        val notebook = repo.createNotebook("non-stroke conflict", null)
        val server = VersionedSyncTestServer(user)
        val engine = SyncEngine(context, repo, auth, { key }, server)
        engine.sync()
        repo.renameNotebook(notebook, "local title")
        val baseline = server.row("notebooks", notebook)!!
        val remoteTitle = "cloud title"
        val remote = JSONObject(baseline.toString())
            .put("title_enc", SyncEngine.hex(Crypto.encryptText(key, remoteTitle)))
            .put("updated_at", "2099-04-01T00:00:00Z")
        server.seed("notebooks", remote, baseline.getLong("sync_version") + 1L)

        engine.sync()
        val conflict = engine.pendingConflicts(user).single { it.tableName == "notebooks" && it.rowId == notebook }
        engine.useCloud("notebooks", notebook, conflict.remoteVersion, conflict.localFingerprint)

        assertEquals(remoteTitle, dbTitle(notebook))
        assertFalse(repo.helper.readableDatabase.rawQuery(
            "select 1 from outbox where table_name = 'notebooks' and row_id = ?", arrayOf(notebook),
        ).use { it.moveToFirst() })
        assertTrue(engine.pendingConflicts(user).none { it.tableName == "notebooks" && it.rowId == notebook })
    }

    private fun pendingQueueDescription(): String = repo.helper.readableDatabase.rawQuery(
        "select table_name, row_id from outbox order by table_name, row_id", null,
    ).use { c -> buildList { while (c.moveToNext()) add("${c.getString(0)}:${c.getString(1)}") }.joinToString() }

    private suspend fun pageWithLayers(): String {
        val notebook = repo.createNotebook("deletion", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        repo.saveStrokes(page, byteArrayOf(1, 2), 1, layer = 0)
        repo.saveStrokes(page, byteArrayOf(3, 4, 5), 2, layer = 2)
        repo.saveStrokes(page, byteArrayOf(6), 1, layer = 7)
        return page
    }

    private data class LayerDeleteFixture(
        val page: String,
        val idsByLayer: Map<Int, String>,
        val baselineVersions: Map<String, Long>,
        val server: VersionedSyncTestServer,
        val engine: SyncEngine,
    )

    private suspend fun acknowledgedThreeLayerDelete(): LayerDeleteFixture {
        val page = pageWithLayers()
        val idsByLayer = repo.helper.readableDatabase.rawQuery(
            "select layer, id from stroke_batches where page_id = ? order by layer", arrayOf(page),
        ).use { c -> buildMap { while (c.moveToNext()) put(c.getInt(0), c.getString(1)) } }
        val server = VersionedSyncTestServer(user)
        val engine = SyncEngine(context, repo, auth, { key }, server)
        engine.sync()
        val baselineVersions = idsByLayer.values.associateWith { id ->
            server.row("stroke_batches", id)!!.getLong("sync_version")
        }
        repo.deletePage(page)
        return LayerDeleteFixture(page, idsByLayer, baselineVersions, server, engine)
    }

    private fun dbTitle(id: String): String = repo.helper.readableDatabase.rawQuery(
        "select title from notebooks where id = ?", arrayOf(id),
    ).use { c -> assertTrue(c.moveToFirst()); c.getString(0) }

    private fun count(table: String): Long = repo.helper.readableDatabase.rawQuery("select count(*) from $table", null).use {
        it.moveToFirst(); it.getLong(0)
    }
}
