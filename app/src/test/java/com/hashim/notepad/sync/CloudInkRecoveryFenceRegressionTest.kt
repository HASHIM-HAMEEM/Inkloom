package com.hashim.notepad.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.InkHistoryStore
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Real SQLite/Robolectric controls for the cloud ink recovery ownership contract. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CloudInkRecoveryFenceRegressionTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var authSecrets: JceProtectedSecretStore
    private lateinit var auth: AuthManager
    private val key = ByteArray(32) { (it + 1).toByte() }
    private val otherKey = ByteArray(32) { (it + 71).toByte() }
    private val user = "00000000-0000-0000-0000-000000000001"
    private val otherUser = "00000000-0000-0000-0000-000000000002"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE).edit().clear().commit()
        authSecrets = JceProtectedSecretStore(
            context.getSharedPreferences("cloud-recovery-${UUID.randomUUID()}", Context.MODE_PRIVATE)
                .also { it.edit().clear().commit() },
            ByteArray(32) { (it + 19).toByte() },
        )
        writeSession(user, "token-1")
        auth = AuthManager(context, authSecrets)
        repo = NotePadRepository(context, "cloud-recovery-${UUID.randomUUID()}.db")
    }

    @After
    fun tearDown() {
        repo.helper.close()
    }

    @Test
    fun accountGenerationTransitionAfterBlockedGetFailsWithoutHistory() {
        val page = page("account-transition")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val thrown = AtomicReference<Throwable?>()
        val transport = blockingTransport(page, entered, release)
        val engine = SyncEngine(context, repo, auth, { key }, transport)
        val worker = thread(start = true, name = "recovery-account-fence") {
            runCatching { engine.refreshPageInkRecovery(page) }.onFailure(thrown::set)
        }
        assertTrue("recovery did not reach its blocking GET", entered.await(5, TimeUnit.SECONDS))
        writeSession(otherUser, "token-2")
        auth.reload()
        release.countDown()
        worker.join(5_000)
        assertFalse("recovery worker did not finish", worker.isAlive)
        assertTrue("expected account-generation fence failure, got ${thrown.get()}", thrown.get() is AccountTransitionException)
        assertEquals(0, historyCount(page))
    }

    @Test
    fun accountTransitionDuringKeyAcquisitionCannotIssueMixedOwnerRequest() {
        val page = page("request-ownership")
        var requests = 0
        var firstRead = true
        val provider = {
            if (firstRead) {
                firstRead = false
                writeSession(otherUser, "token-2")
                auth.reload()
            }
            key
        }
        val transport = SyncJsonTransport { _, _, _, _, _ ->
            requests += 1
            HttpResponse(200, "[]".toByteArray())
        }

        val failure = runCatching {
            SyncEngine(context, repo, auth, provider, transport).refreshPageInkRecovery(page)
        }.exceptionOrNull()
        assertTrue("must reject changed ownership before requesting cloud data", failure is AccountTransitionException)
        assertEquals(0, requests)
        assertEquals(0, historyCount(page))
    }

    @Test
    fun keyTransitionAfterBlockedGetFailsWithoutHistory() {
        val page = page("key-transition")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val thrown = AtomicReference<Throwable?>()
        var currentKey = key
        val transport = blockingTransport(page, entered, release)
        val engine = SyncEngine(context, repo, auth, { currentKey }, transport)
        val worker = thread(start = true, name = "recovery-key-fence") {
            runCatching { engine.refreshPageInkRecovery(page) }.onFailure(thrown::set)
        }
        assertTrue("recovery did not reach its blocking GET", entered.await(5, TimeUnit.SECONDS))
        currentKey = otherKey
        release.countDown()
        worker.join(5_000)
        assertFalse("recovery worker did not finish", worker.isAlive)
        assertTrue("expected key fence failure, got ${thrown.get()}", thrown.get() is AccountTransitionException)
        assertEquals(0, historyCount(page))
    }

    @Test
    fun sameSessionRecoverySucceedsAndStoresDecryptedHistory() {
        val page = page("positive")
        val recovered = byteArrayOf(8, 9, 10)
        val engine = SyncEngine(context, repo, auth, { key }, responseTransport(page, key, recovered))

        assertEquals(1, engine.refreshPageInkRecovery(page))
        val revisions = kotlinx.coroutines.runBlocking { InkHistoryStore(repo).revisions(page) }
        assertEquals(1, revisions.size)
        assertArrayEquals(recovered, revisions.single().data)
        assertEquals("current-cloud-version", revisions.single().source)
    }

    @Test
    fun httpFailureAndCancellationLeaveNoHistory() {
        val page = page("failed")
        val failureTransport = SyncJsonTransport { _, _, _, _, _ -> HttpResponse(503, "offline".toByteArray()) }
        val failure = runCatching { SyncEngine(context, repo, auth, { key }, failureTransport).refreshPageInkRecovery(page) }.exceptionOrNull()
        assertTrue(failure is HttpException)
        assertEquals(0, historyCount(page))

        val cancellationTransport = SyncJsonTransport { _, _, _, _, _ -> throw kotlinx.coroutines.CancellationException("cancelled") }
        val cancellation = runCatching { SyncEngine(context, repo, auth, { key }, cancellationTransport).refreshPageInkRecovery(page) }.exceptionOrNull()
        assertTrue(cancellation is kotlinx.coroutines.CancellationException)
        assertEquals(0, historyCount(page))
    }

    @Test
    fun malformedLaterRowCannotPartiallyWriteEarlierRow() {
        val page = page("malformed")
        val valid = JSONObject()
            .put("page_id", page).put("layer", 0).put("revision", 1).put("stroke_count", 1)
            .put("data_enc", SyncEngine.hex(Crypto.encrypt(key, byteArrayOf(1))))
            .put("updated_at", "2026-01-01T00:00:00Z")
        val wrongPage = JSONObject(valid.toString()).put("page_id", "not-the-requested-page")
        val transport = SyncJsonTransport { _, _, _, _, _ -> HttpResponse(200, JSONArray().put(valid).put(wrongPage).toString().toByteArray()) }

        val failure = runCatching { SyncEngine(context, repo, auth, { key }, transport).refreshPageInkRecovery(page) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("malformed response must not partially publish history", 0, historyCount(page))
    }

    @Test
    fun keyTransitionDetectedAfterFirstInsertRollsBackWholeTransaction() {
        val page = page("rollback")
        val first = recoveryRow(page, 1, byteArrayOf(1, 2))
        val second = recoveryRow(page, 2, byteArrayOf(3, 4))
        val transport = SyncJsonTransport { _, _, _, _, _ -> HttpResponse(200, JSONArray().put(first).put(second).toString().toByteArray()) }
        var calls = 0
        var transitioned = false
        val provider = {
            calls += 1
            if (calls == 11) transitioned = true
            if (transitioned) otherKey else key
        }

        val failure = runCatching { SyncEngine(context, repo, auth, provider, transport).refreshPageInkRecovery(page) }.exceptionOrNull()
        assertTrue("expected transaction fence failure, got $failure", failure is AccountTransitionException)
        assertEquals("fenced transaction must roll back its first insert", 0, historyCount(page))
    }

    @Test
    fun missingOrDeletedPageIsNotARecoveryWriteTarget() {
        val missing = "missing-${UUID.randomUUID()}"
        var requests = 0
        val transport = SyncJsonTransport { _, _, _, _, _ -> requests++; HttpResponse(200, "[]".toByteArray()) }
        assertEquals(0, SyncEngine(context, repo, auth, { key }, transport).refreshPageInkRecovery(missing))
        assertEquals(0, requests)
    }

    private fun page(title: String): String = kotlinx.coroutines.runBlocking {
        val notebook = repo.createNotebook(title, null)
        repo.addPage(notebook, PageKind.BLANK)
    }

    private fun blockingTransport(page: String, entered: CountDownLatch, release: CountDownLatch): SyncJsonTransport =
        SyncJsonTransport { method, path, _, _, _ ->
            if (method == "GET" && path.startsWith("/rest/v1/stroke_batches?")) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "blocking recovery transport timed out" }
                HttpResponse(200, JSONArray().put(recoveryRow(page, 3, byteArrayOf(8, 9))).toString().toByteArray())
            } else HttpResponse(200, "[]".toByteArray())
        }

    private fun responseTransport(page: String, encryptionKey: ByteArray, data: ByteArray): SyncJsonTransport =
        SyncJsonTransport { method, path, _, _, _ ->
            if (method == "GET" && path.startsWith("/rest/v1/stroke_batches?")) {
                HttpResponse(200, JSONArray().put(recoveryRow(page, 3, data, encryptionKey)).toString().toByteArray())
            } else HttpResponse(200, "[]".toByteArray())
        }

    private fun recoveryRow(page: String, revision: Int, data: ByteArray, encryptionKey: ByteArray = key) = JSONObject()
        .put("page_id", page).put("layer", 0).put("revision", revision).put("stroke_count", data.size)
        .put("data_enc", SyncEngine.hex(Crypto.encrypt(encryptionKey, data)))
        .put("updated_at", "2026-01-01T00:00:00Z")

    private fun historyCount(page: String): Int = repo.helper.readableDatabase.rawQuery(
        "select count(*) from ink_history where page_id = ?", arrayOf(page),
    ).use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getInt(0) }

    private fun writeSession(userId: String, token: String) {
        authSecrets.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject()
                .put("user_id", userId).put("email", "$userId@example.test")
                .put("access_token", token).put("refresh_token", "refresh-$token")
                .put("expires_at", System.currentTimeMillis() + 3_600_000)
                .toString().toByteArray(Charsets.UTF_8),
        )
    }
}
