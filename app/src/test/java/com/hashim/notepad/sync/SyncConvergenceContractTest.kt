package com.hashim.notepad.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SyncConvergenceContractTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var authSecrets: JceProtectedSecretStore
    private val key = ByteArray(32) { (it + 1).toByte() }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE).edit().clear().commit()
        val protectedPrefs = context.getSharedPreferences("notepad.protected-secrets", Context.MODE_PRIVATE)
        protectedPrefs.edit().clear().commit()
        authSecrets = JceProtectedSecretStore(protectedPrefs, ByteArray(32) { 3 })
        writeSession(USER, "token-1")
        NotePadRepository::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            set(null, null)
        }
        context.deleteDatabase("notepad.db")
        repo = NotePadRepository.get(context)
    }

    @Test
    fun lateCommitIsFoundOnNextRunAndUnchangedVersionIsSkippedAfterFullScan() {
        var notebookGets = 0
        val remote = remoteNotebook("00000000-0000-0000-0000-000000000099", "late", 7)
        val server = VersionedSyncTestServer(USER)
        server.beforeRequest = { method, path, _ ->
            if (method == "GET" && path.startsWith("/rest/v1/notebooks?")) notebookGets++
        }
        val engine = engine(server)

        engine.sync()
        server.seed("notebooks", remote, 7)
        val second = engine.sync()
        val third = engine.sync()

        assertEquals(1, second.pulled)
        assertEquals(0, third.pulled)
        assertTrue(notebookGets >= 3)
        assertTrue(server.mutableGetPaths.all { it.contains("order=sync_version.asc,id.asc") })
        assertEquals(null, engine.meta("pull.notebooks"))
        assertTrue(repo.helper.readableDatabase.rawQuery(
            "select 1 from ${SyncConvergence.LOCAL_VERSIONS} where user_id = ? and table_name = 'notebooks' and row_id = ? and server_version = 7",
            arrayOf(USER, remote.getString("id")),
        ).use { it.moveToFirst() })
    }

    @Test
    fun ownerlessLegacyStateIsRetainedWithoutAssigningItToFirstAccount() {
        val db = repo.helper.writableDatabase
        db.execSQL("create table sync_versions(table_name text, row_id text, server_version integer)")
        db.execSQL("create table sync_conflicts(table_name text, row_id text, local_payload text, remote_payload text, remote_version integer, created_at integer, state text)")
        db.execSQL("insert into sync_versions values ('notebooks', 'legacy-row', 9)")
        db.execSQL("insert into sync_conflicts values ('notebooks', 'legacy-row', '{}', '{}', 9, 1, 'pending')")

        val visible = engine(VersionedSyncTestServer(USER)).pendingConflicts(USER)

        assertTrue(visible.isEmpty())
        assertEquals(0L, db.rawQuery("select count(*) from ${SyncConvergence.LOCAL_VERSIONS} where user_id = ?", arrayOf(USER)).use { it.moveToFirst(); it.getLong(0) })
        assertEquals(1L, db.rawQuery("select count(*) from sync_versions where row_id = 'legacy-row'", null).use { it.moveToFirst(); it.getLong(0) })
        assertEquals(1L, db.rawQuery("select count(*) from sync_conflicts where row_id = 'legacy-row'", null).use { it.moveToFirst(); it.getLong(0) })
        assertFalse(db.rawQuery("select 1 from sqlite_master where type = 'view' and name in ('sync_versions', 'sync_conflicts')", null).use { it.moveToFirst() })
    }

    @Test
    fun verifiedServerVersionWinsOverOlderClientTimestampOnExistingRow() {
        val server = VersionedSyncTestServer(USER)
        server.seed("notebooks", remoteNotebook("clock-row", "old title", 1), 1)
        val engine = engine(server)
        engine.sync()

        // The newer server commit intentionally carries an older client-looking timestamp.
        server.seed("notebooks", remoteNotebook("clock-row", "new title", 2, "2020-01-01T00:00:00Z"), 2)
        val result = engine.sync()

        assertEquals(1, result.pulled)
        assertEquals("new title", repo.helper.readableDatabase.rawQuery("select title from notebooks where id = 'clock-row'", null).use { it.moveToFirst(); it.getString(0) })
        assertTrue(repo.helper.readableDatabase.rawQuery(
            "select 1 from ${SyncConvergence.LOCAL_VERSIONS} where user_id = ? and table_name = 'notebooks' and row_id = 'clock-row' and server_version = 2",
            arrayOf(USER),
        ).use { it.moveToFirst() })
    }

    @Test
    fun serverCasConflictRetainsOutboxAndBothPayloads() {
        val notebook = kotlinx.coroutines.runBlocking { repo.createNotebook("local", null) }
        val cloud = remoteNotebook(notebook, "cloud", 5)
        val server = VersionedSyncTestServer(USER)
        server.seed("notebooks", cloud, 5)

        val result = engine(server).sync()
        val db = repo.helper.writableDatabase

        assertTrue(result.retainedConflicts > 0)
        assertTrue(db.rawQuery("select 1 from outbox where table_name = 'notebooks' and row_id = ?", arrayOf(notebook)).use { it.moveToFirst() })
        assertTrue(db.rawQuery("select 1 from ${SyncConvergence.LOCAL_CONFLICTS} where user_id = ? and table_name = 'notebooks' and row_id = ? and state = 'pending'", arrayOf(USER, notebook)).use { it.moveToFirst() })
        val retained = db.rawQuery("select remote_payload from ${SyncConvergence.LOCAL_CONFLICTS} where user_id = ? and table_name = 'notebooks' and row_id = ?", arrayOf(USER, notebook)).use {
            it.moveToFirst(); JSONObject(it.getString(0))
        }
        assertEquals("cloud", Crypto.decryptText(key, SyncEngine.unhex(retained.getString("title_enc"))))
        assertEquals(5L, retained.getLong("sync_version"))
    }

    @Test
    fun pendingConflictListIsScopedToCapturedCurrentUser() {
        val notebook = kotlinx.coroutines.runBlocking { repo.createNotebook("local", null) }
        val server = VersionedSyncTestServer(USER)
        server.seed("notebooks", remoteNotebook(notebook, "cloud", 5), 5)
        val engine = engine(server)
        engine.sync()
        repo.helper.writableDatabase.execSQL(
            "insert into ${SyncConvergence.LOCAL_CONFLICTS}(user_id, table_name, row_id, remote_payload, remote_version, created_at, state, local_fingerprint) values (?, 'notebooks', 'other-row', ?, 9, ?, 'pending', '')",
            arrayOf<Any>("other-user", remoteNotebook("other-row", "other", 9).toString(), System.currentTimeMillis()),
        )

        val visible = engine.pendingConflicts(USER)
        assertTrue(visible.all { it.rowId != "other-row" })
        assertTrue(visible.any { it.rowId == notebook })
    }

    @Test
    fun keepLocalCasReraceRetainsNewCloudCandidateAndOutbox() {
        val notebook = kotlinx.coroutines.runBlocking { repo.createNotebook("local", null) }
        val server = VersionedSyncTestServer(USER)
        server.seed("notebooks", remoteNotebook(notebook, "cloud", 5), 5)
        val engine = engine(server)
        engine.sync()
        val conflict = engine.pendingConflicts(USER).single { it.rowId == notebook }
        server.beforeRequest = { method, path, _ ->
            if (method == "POST" && path == SyncConvergence.RPC) server.seed("notebooks", remoteNotebook(notebook, "cloud-reraced", 6), 6)
        }

        var threw = false
        try { engine.keepLocal("notebooks", notebook, conflict.remoteVersion, conflict.localFingerprint) } catch (_: SyncConvergence.ResolutionException) { threw = true }
        assertTrue(threw)
        assertTrue(repo.helper.readableDatabase.rawQuery("select 1 from outbox where table_name = 'notebooks' and row_id = ?", arrayOf(notebook)).use { it.moveToFirst() })
        assertTrue(engine.pendingConflicts(USER).single { it.rowId == notebook }.remoteVersion == 6L)
    }

    @Test
    fun localEditDuringKeepLocalChoiceIsNotCleared() {
        val notebook = kotlinx.coroutines.runBlocking { repo.createNotebook("local", null) }
        val server = VersionedSyncTestServer(USER)
        server.seed("notebooks", remoteNotebook(notebook, "cloud", 5), 5)
        val engine = engine(server)
        engine.sync()
        val conflict = engine.pendingConflicts(USER).single { it.rowId == notebook }
        server.afterRequest = { method, path, _, _ ->
            if (method == "POST" && path == SyncConvergence.RPC) {
                repo.helper.writableDatabase.execSQL("update notebooks set title = ?, updated_at = ? where id = ?", arrayOf<Any>("edited-during-choice", System.currentTimeMillis(), notebook))
                repo.helper.writableDatabase.execSQL("insert or ignore into outbox(table_name, row_id) values ('notebooks', ?)", arrayOf(notebook))
            }
        }

        val result = engine.keepLocal("notebooks", notebook, conflict.remoteVersion, conflict.localFingerprint)
        assertTrue(result.resolved)
        assertTrue(result.message.orEmpty().contains("newer local edit"))
        assertTrue(repo.helper.readableDatabase.rawQuery("select 1 from outbox where table_name = 'notebooks' and row_id = ?", arrayOf(notebook)).use { it.moveToFirst() })
        assertEquals("edited-during-choice", repo.helper.readableDatabase.rawQuery("select title from notebooks where id = ?", arrayOf(notebook)).use { it.moveToFirst(); it.getString(0) })
    }

    @Test
    fun serverCasAllowsOnlyOneWinnerForSameExpectedVersion() {
        val server = VersionedSyncTestServer(USER)
        val row = remoteNotebook("cas-row", "initial", 4)
        server.seed("notebooks", row, 4)
        // Keep both requests identical at expected_version=4; the synchronized fake decides the winner.
        val first = SyncConvergence.parse(server.json(
            "POST", SyncConvergence.RPC, "token-1",
            SyncConvergence.body("notebooks", remoteNotebook("cas-row", "winner", "2026-01-01T00:00:00Z"), 4), emptyMap(),
        ).text)
        val second = SyncConvergence.parse(server.json(
            "POST", SyncConvergence.RPC, "token-1",
            SyncConvergence.body("notebooks", remoteNotebook("cas-row", "loser", "2026-01-01T00:00:00Z"), 4), emptyMap(),
        ).text)
        assertTrue(first.applied xor second.applied)
        assertTrue(first.conflict xor second.conflict)
        assertEquals(5L, (first.row ?: second.row)!!.getLong("sync_version"))
    }

    @Test
    fun accountTransitionDuringPullDoesNotApplyRowVersionOrAck() {
        val remote = remoteNotebook("account-stale", "must not apply", 8)
        val server = VersionedSyncTestServer(USER)
        server.seed("notebooks", remote, 8)
        val auth = AuthManager(context, authSecrets)
        server.beforeRequest = { method, path, _ ->
            if (method == "GET" && path.startsWith("/rest/v1/notebooks?")) {
                writeSession("other-user", "token-2")
                auth.reload()
            }
        }
        var transitioned = false
        try {
            engine(server, auth = auth).sync()
        } catch (_: AccountTransitionException) {
            transitioned = true
        }
        assertTrue(transitioned)
        assertFalse(repo.helper.readableDatabase.rawQuery("select 1 from notebooks where id = 'account-stale'", null).use { it.moveToFirst() })
        assertFalse(repo.helper.readableDatabase.rawQuery("select 1 from ${SyncConvergence.LOCAL_VERSIONS} where user_id = '${USER}' and row_id = 'account-stale'", null).use { it.moveToFirst() })
        assertEquals(null, engine(server, auth = auth).meta("pull.notebooks"))
    }

    @Test
    fun keyTransitionDuringPullDoesNotApplyRowVersionOrAck() {
        val remote = remoteNotebook("key-stale", "must not apply", 9)
        val server = VersionedSyncTestServer(USER)
        server.seed("notebooks", remote, 9)
        var currentKey = key
        server.beforeRequest = { method, path, _ ->
            if (method == "GET" && path.startsWith("/rest/v1/notebooks?")) currentKey = ByteArray(32) { (it + 77).toByte() }
        }
        var transitioned = false
        try {
            engine(server, keyProvider = { currentKey }).sync()
        } catch (_: AccountTransitionException) {
            transitioned = true
        }
        assertTrue(transitioned)
        assertFalse(repo.helper.readableDatabase.rawQuery("select 1 from notebooks where id = 'key-stale'", null).use { it.moveToFirst() })
        assertFalse(repo.helper.readableDatabase.rawQuery("select 1 from ${SyncConvergence.LOCAL_VERSIONS} where user_id = '${USER}' and row_id = 'key-stale'", null).use { it.moveToFirst() })
    }

    @Test
    fun unsupportedServerFailsClosedWithoutDeprecatedWritePath() {
        val requests = mutableListOf<String>()
        val transport = SyncJsonTransport { method, path, _, _, _ ->
            requests += "$method $path"
            if (method == "POST" && path == "/rest/v1/rpc/sync_capabilities") {
                HttpResponse(200, JSONArray().put(JSONObject().put("schema_version", "sync_legacy.v0")).toString().toByteArray())
            } else HttpResponse(200, "[]".toByteArray())
        }
        var failedClosed = false
        try {
            engine(transport).sync()
        } catch (_: SyncCompatibilityException) {
            failedClosed = true
        }
        assertTrue(failedClosed)
        assertEquals(listOf("POST /rest/v1/rpc/sync_capabilities"), requests)
        assertFalse(requests.any { it.contains("on_conflict") || it.contains("sync_apply_row") || it.contains("/rest/v1/notebooks") })
    }

    @Test
    fun revokedResponseStopsWithoutUnsafeFallback() {
        val transport = SyncJsonTransport { _, _, _, _, _ -> HttpResponse(401, "revoked".toByteArray()) }
        var threw = false
        try {
            engine(transport).sync()
        } catch (e: HttpException) {
            threw = e.code == 401
        }
        assertTrue(threw)
    }

    @Test
    fun appliedResponseWithoutCommittedVersionFailsClosedAndRetainsOutbox() {
        val notebook = kotlinx.coroutines.runBlocking { repo.createNotebook("malformed-success", null) }
        val transport = SyncJsonTransport { method, path, _, _, _ ->
            when {
                method == "POST" && path == "/rest/v1/rpc/sync_capabilities" -> HttpResponse(
                    200,
                    JSONArray().put(JSONObject().put("schema_version", SyncConvergence.SCHEMA_VERSION)).toString().toByteArray(),
                )
                method == "POST" && path == SyncConvergence.RPC -> HttpResponse(
                    200,
                    JSONArray().put(JSONObject().put("applied", true).put("inserted", true).put("conflict", false)).toString().toByteArray(),
                )
                else -> HttpResponse(200, "[]".toByteArray())
            }
        }

        val failure = runCatching { engine(transport).sync() }.exceptionOrNull()

        assertTrue(failure is SyncCompatibilityException)
        assertTrue(repo.helper.readableDatabase.rawQuery(
            "select 1 from outbox where table_name = 'notebooks' and row_id = ?",
            arrayOf(notebook),
        ).use { it.moveToFirst() })
    }

    @Test
    fun conflictWithoutCurrentRowFailsClosedAndRetainsOutboxWithoutCandidate() {
        assertMalformedConflictRetainsOutbox(currentRow = null)
    }

    @Test
    fun conflictWithNonPositiveVersionFailsClosedAndRetainsOutboxWithoutCandidate() {
        assertMalformedConflictRetainsOutbox(JSONObject().put("id", "foreign-row").put("sync_version", 0))
    }

    @Test
    fun conflictWithMissingVersionFailsClosedAndRetainsOutboxWithoutCandidate() {
        assertMalformedConflictRetainsOutbox(JSONObject().put("id", "foreign-row"))
    }

    private fun assertMalformedConflictRetainsOutbox(currentRow: JSONObject?) {
        val notebook = kotlinx.coroutines.runBlocking { repo.createNotebook("malformed-conflict", null) }
        val transport = SyncJsonTransport { method, path, _, _, _ ->
            when {
                method == "POST" && path == "/rest/v1/rpc/sync_capabilities" -> HttpResponse(
                    200,
                    JSONArray().put(JSONObject().put("schema_version", SyncConvergence.SCHEMA_VERSION)).toString().toByteArray(),
                )
                method == "POST" && path == SyncConvergence.RPC -> HttpResponse(
                    200,
                    JSONArray().put(JSONObject().apply {
                        put("applied", false).put("inserted", false).put("conflict", true)
                        currentRow?.let { put("current_row", it) }
                    }).toString().toByteArray(),
                )
                else -> HttpResponse(200, "[]".toByteArray())
            }
        }

        val failure = runCatching { engine(transport).sync() }.exceptionOrNull()

        assertTrue(failure is SyncCompatibilityException)
        val db = repo.helper.readableDatabase
        assertTrue(db.rawQuery(
            "select 1 from outbox where table_name = 'notebooks' and row_id = ?",
            arrayOf(notebook),
        ).use { it.moveToFirst() })
        assertFalse(db.rawQuery(
            "select 1 from ${SyncConvergence.LOCAL_CONFLICTS} where user_id = ? and table_name = 'notebooks' and row_id = ?",
            arrayOf(USER, notebook),
        ).use { it.moveToFirst() })
        assertFalse(db.rawQuery(
            "select 1 from ${SyncConvergence.CONFLICT_ARCHIVE} where user_id = ? and table_name = 'notebooks' and row_id = ?",
            arrayOf(USER, notebook),
        ).use { it.moveToFirst() })
    }

    private fun remoteNotebook(id: String, title: String, version: Long, updatedAt: String = "2026-01-01T00:00:00Z") = JSONObject().apply {
        put("id", id)
        put("user_id", USER)
        put("title_enc", SyncEngine.hex(Crypto.encryptText(key, title)))
        put("cover_color", JSONObject.NULL)
        put("folder_id", JSONObject.NULL)
        put("document_kind", "notes")
        put("last_page_index", 0)
        put("last_opened_at", JSONObject.NULL)
        put("file_asset_id", JSONObject.NULL)
        put("file_mime_type", JSONObject.NULL)
        put("original_filename", JSONObject.NULL)
        put("language", "ar")
        put("sort_order", 0)
        put("deleted_at", JSONObject.NULL)
        put("created_at", "2026-01-01T00:00:00Z")
        put("updated_at", updatedAt)
        put("sync_version", version)
    }

    private fun remoteNotebook(id: String, title: String, updatedAt: String): JSONObject = remoteNotebook(id, title, 0L, updatedAt)

    private fun writeSession(userId: String, token: String) {
        authSecrets.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject().put("user_id", userId).put("email", "$userId@example.test")
                .put("access_token", token).put("refresh_token", "refresh-$token")
                .put("expires_at", System.currentTimeMillis() + 3_600_000)
                .toString().toByteArray(Charsets.UTF_8),
        )
    }

    private fun engine(
        transport: SyncJsonTransport,
        auth: AuthManager = AuthManager(context, authSecrets),
        keyProvider: () -> ByteArray = { key },
    ): SyncEngine = SyncEngine(context, repo, auth, keyProvider, transport)

    private companion object {
        const val USER = "00000000-0000-0000-0000-000000000001"
    }
}
