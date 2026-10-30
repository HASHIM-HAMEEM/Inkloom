package com.hashim.notepad.sync

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.NotePadRepository
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals

/**
 * Host-side ownership-boundary tests. These use the real Android Context, SharedPreferences,
 * SQLite setup, and JCE protected-store seam; they do not claim Android Keystore or backend proof.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ProtectedRecoveryOwnershipTest {
    private lateinit var context: Context
    private lateinit var protectedPrefs: android.content.SharedPreferences
    private lateinit var authPrefs: android.content.SharedPreferences
    private lateinit var syncPrefs: android.content.SharedPreferences
    private lateinit var store: JceProtectedSecretStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        protectedPrefs = context.getSharedPreferences("protected-recovery-ownership", Context.MODE_PRIVATE)
        authPrefs = context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE)
        syncPrefs = context.getSharedPreferences("notepad.sync", Context.MODE_PRIVATE)
        protectedPrefs.edit().clear().commit()
        authPrefs.edit().clear().commit()
        syncPrefs.edit().clear().commit()
        NotePadRepository::class.java.getDeclaredField("instance").apply {
            isAccessible = true
            set(null, null)
        }
        context.deleteDatabase("notepad.db")
        store = JceProtectedSecretStore(protectedPrefs, ByteArray(32) { (it + 19).toByte() })
    }

    @Test
    fun blockedProtectedWriteCannotPassRecoveryReadCommitBoundary() {
        val auth = AuthManager(context, store)
        val readEntered = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val writeEntered = CountDownLatch(1)
        val writeFinished = CountDownLatch(1)

        val reader = Thread {
            auth.withSyncReadOwnership {
                readEntered.countDown()
                check(releaseRead.await(2, TimeUnit.SECONDS))
            }
        }
        val writer = Thread {
            check(readEntered.await(2, TimeUnit.SECONDS))
            auth.withSyncWriteOwnership {
                writeEntered.countDown()
                store.write(ProtectedSecretNames.CONTENT_KEY, byteArrayOf(7, 8, 9))
                writeFinished.countDown()
            }
        }
        reader.start()
        writer.start()

        assertTrue(readEntered.await(2, TimeUnit.SECONDS))
        assertFalse("secret mutation must wait for the fenced read commit", writeEntered.await(100, TimeUnit.MILLISECONDS))
        assertFalse("secret mutation must not be observable before ownership release", protectedPrefs.contains(ProtectedSecretNames.CONTENT_KEY))
        releaseRead.countDown()
        assertTrue(writeFinished.await(2, TimeUnit.SECONDS))
        assertArrayEquals(byteArrayOf(7, 8, 9), store.read(ProtectedSecretNames.CONTENT_KEY))
        reader.join(2_000)
        writer.join(2_000)
    }

    @Test
    fun reloadAndManagedLoginCannotPublishAStaleProtectedSession() {
        val initial = Session("owner-a", "a@example.test", "token-a", "refresh-a", System.currentTimeMillis() + 3_600_000)
        val newer = Session("owner-b", "b@example.test", "token-b", "refresh-b", System.currentTimeMillis() + 3_600_000)
        val readEntered = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val writerStarted = CountDownLatch(1)
        val writerFinished = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val blockRead = java.util.concurrent.atomic.AtomicBoolean(false)
        val observed = object : ProtectedSecretStore by store {
            override fun read(name: String): ByteArray? {
                val result = store.read(name)
                if (name == ProtectedSecretNames.AUTH_SESSION && blockRead.compareAndSet(true, false)) {
                    readEntered.countDown()
                    check(releaseRead.await(3, TimeUnit.SECONDS))
                }
                return result
            }
        }
        val auth = AuthManager(context, observed)
        val persist = AuthManager::class.java.getDeclaredMethod("store", Session::class.java).apply { isAccessible = true }
        persist.invoke(auth, initial)
        blockRead.set(true)
        val reloader = Thread { runCatching { auth.reload() }.onFailure(failure::set) }
        val writer = Thread {
            writerStarted.countDown()
            runCatching { persist.invoke(auth, newer) }.onFailure(failure::set)
            writerFinished.countDown()
        }
        try {
            reloader.start()
            assertTrue(readEntered.await(3, TimeUnit.SECONDS))
            writer.start()
            assertTrue(writerStarted.await(3, TimeUnit.SECONDS))
            assertFalse("managed login must not overtake the protected reload read", writerFinished.await(100, TimeUnit.MILLISECONDS))
        } finally {
            releaseRead.countDown()
            reloader.join(3_000)
            writer.join(3_000)
        }
        assertFalse(reloader.isAlive)
        assertFalse(writer.isAlive)
        assertNull(failure.get())
        org.junit.Assert.assertEquals(newer, auth.session.value)
        org.junit.Assert.assertEquals("owner-b", JSONObject(String(store.read(ProtectedSecretNames.AUTH_SESSION)!!, Charsets.UTF_8)).getString("user_id"))
    }

    @Test
    fun signOutRemovesProtectedSessionAndLegacyMetadataWithoutPlaintextFallback() {
        store.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject().put("user_id", "owner-a").put("email", "a@example.test")
                .put("access_token", "token-a").put("refresh_token", "refresh-a")
                .put("expires_at", System.currentTimeMillis() + 3_600_000)
                .toString().toByteArray(Charsets.UTF_8),
        )
        authPrefs.edit().putString("uid", "owner-a").putString("access", "stale").commit()
        val auth = AuthManager(context, store)

        auth.signOut()

        assertNull(auth.session.value)
        assertNull(store.read(ProtectedSecretNames.AUTH_SESSION))
        assertFalse(authPrefs.contains("access"))
        assertFalse(authPrefs.contains("uid"))
    }

    @Test
    fun accountTransitionQuarantinesAmbiguousTombstoneWithoutSendingItToNewOwner() {
        store.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject().put("user_id", "owner-a").put("email", "a@example.test")
                .put("access_token", "token-a").put("refresh_token", "refresh-a")
                .put("expires_at", System.currentTimeMillis() + 3_600_000)
                .toString().toByteArray(Charsets.UTF_8),
        )
        store.write(ProtectedSecretNames.CONTENT_KEY, byteArrayOf(1, 2, 3, 4))
        val manager = SyncManager(context, store)
        val db = manager.repo.helper.writableDatabase
        db.execSQL(
            "insert into stroke_delete_tombstones(id,page_id,layer,revision,stroke_count,data,deleted_at,updated_at) values (?,?,?,?,?,?,?,?)",
            arrayOf("old-stroke", "old-page", 0, 1, 1, byteArrayOf(9), 10L, 10L),
        )
        db.execSQL("insert into outbox(table_name,row_id) values('stroke_batches','old-page')")

        manager.onSignedIn("owner-b")

        assertNull(store.read(ProtectedSecretNames.CONTENT_KEY))
        assertTrue(db.rawQuery("select 1 from stroke_delete_tombstones where id='old-stroke'", null).use { it.moveToFirst() })
        assertFalse(db.rawQuery("select 1 from outbox where table_name='stroke_batches' and row_id='old-page'", null).use { it.moveToFirst() })
        assertTrue(db.rawQuery("select 1 from stroke_delete_tombstones where id='old-stroke' and quarantined=1", null).use { it.moveToFirst() })
        // A new queue entry must not revive ambiguous data from the previous account.
        db.execSQL("insert into outbox(table_name,row_id) values('stroke_batches','old-page')")
        val engineField = SyncManager::class.java.getDeclaredField("engine").apply { isAccessible = true }
        val engine = engineField.get(manager) as SyncEngine
        val rowsMethod = SyncEngine::class.java.getDeclaredMethod("rowsForOutbox", String::class.java, String::class.java).apply { isAccessible = true }
        val outgoing = rowsMethod.invoke(engine, "stroke_batches", "old-page") as List<*>
        assertTrue("fresh queue must not re-publish quarantined old-owner bytes", outgoing.isEmpty())
    }

    @Test
    fun accountTransitionClearsOldOwnerAssetPathBeforeRequeueingLocalBytes() {
        seedProtectedSession("owner-a")
        syncPrefs.edit().putString("uid", "owner-a").commit()
        store.write(ProtectedSecretNames.CONTENT_KEY, byteArrayOf(1, 2, 3, 4))
        val manager = SyncManager(context, store)
        val db = manager.repo.helper.writableDatabase
        db.execSQL(
            "insert into assets(id,kind,local_path,storage_key,byte_size,sha256,created_at) values (?,?,?,?,?,?,?)",
            arrayOf<Any>("asset-owner-a", "image", "/tmp/asset-owner-a", "owner-a/asset-owner-a", 3L, "hash", 10L),
        )

        seedProtectedSession("owner-b")
        manager.auth.reload()
        manager.onSignedIn("owner-a")

        assertTrue(db.rawQuery("select 1 from assets where id = 'asset-owner-a' and storage_key is null", null).use { it.moveToFirst() })
        assertTrue(db.rawQuery("select 1 from outbox where table_name = 'assets' and row_id = 'asset-owner-a'", null).use { it.moveToFirst() })
    }

    @Test
    fun accountTransitionClearsOldSyncTimestampPendingHeadlineAndPassphraseState() {
        seedProtectedSession("owner-a")
        syncPrefs.edit().putString("uid", "owner-a").putLong("last_sync", 123456789L).commit()
        store.write(ProtectedSecretNames.CONTENT_KEY, byteArrayOf(1, 2, 3, 4))
        val manager = SyncManager(context, store)
        @Suppress("UNCHECKED_CAST")
        val passphraseState = SyncManager::class.java.getDeclaredField("_passphraseOnServer").apply { isAccessible = true }
            .get(manager) as kotlinx.coroutines.flow.MutableStateFlow<Any?>
        passphraseState.value = true
        kotlinx.coroutines.runBlocking { manager.repo.createNotebook("requeued for owner-b", null) }

        seedProtectedSession("owner-b")
        manager.auth.reload()
        manager.onSignedIn("owner-a")

        assertEquals(0L, syncPrefs.getLong("last_sync", -1L))
        assertEquals(0L, manager.status.value.lastSyncAt)
        assertTrue(manager.status.value.pending > 0)
        assertEquals("Ready to sync", com.hashim.notepad.ui.accountSyncHeadline(
            SyncState.IDLE, manager.passphraseOnServer.value, conflictCount = 0, pending = manager.status.value.pending,
        ))
        assertNull("passphrase existence must be re-queried for the new owner", manager.passphraseOnServer.value)
    }

    @Test
    fun restartReconcilesAuthOwnerChangedBeforeTombstoneQuarantine() {
        seedProtectedSession("owner-a")
        syncPrefs.edit().putString("uid", "owner-a").commit()
        store.write(ProtectedSecretNames.CONTENT_KEY, byteArrayOf(1, 2, 3, 4))
        val original = SyncManager(context, store)
        seedInterruptedDelete(original, "restart-stroke")
        // Emulate a process stop after auth B was durably stored, before sync metadata/DB changed.
        seedProtectedSession("owner-b")

        val restarted = SyncManager(context, store)

        org.junit.Assert.assertEquals("owner-b", syncPrefs.getString("uid", null))
        assertNull(restarted.key())
        assertNull(store.read(ProtectedSecretNames.CONTENT_KEY))
        assertQuarantined(restarted, "restart-stroke")
    }

    @Test
    fun failedKeyCleanupLeavesReplayableOwnerMarkerAndCannotExposeOldKey() {
        seedProtectedSession("owner-a")
        syncPrefs.edit().putString("uid", "owner-a").commit()
        store.write(ProtectedSecretNames.CONTENT_KEY, byteArrayOf(5, 6, 7, 8))
        val original = SyncManager(context, store)
        seedInterruptedDelete(original, "interrupted-stroke")
        seedProtectedSession("owner-b")
        val interruptedStore = object : ProtectedSecretStore by store {
            override fun delete(name: String) {
                if (name == ProtectedSecretNames.CONTENT_KEY) throw java.io.IOException("synthetic interrupted key cleanup")
                store.delete(name)
            }
        }

        val interrupted = SyncManager(context, interruptedStore)

        org.junit.Assert.assertEquals("owner-a", syncPrefs.getString("uid", null))
        assertNull("old owner's key must remain unavailable despite durable bytes", interrupted.key())
        assertQuarantined(interrupted, "interrupted-stroke")
        val resumed = SyncManager(context, store)
        org.junit.Assert.assertEquals("owner-b", syncPrefs.getString("uid", null))
        assertNull(resumed.key())
        assertNull(store.read(ProtectedSecretNames.CONTENT_KEY))
        assertQuarantined(resumed, "interrupted-stroke")
    }

    private fun seedProtectedSession(owner: String) {
        store.write(ProtectedSecretNames.AUTH_SESSION, JSONObject()
            .put("user_id", owner).put("email", "$owner@example.test")
            .put("access_token", "token-$owner").put("refresh_token", "refresh-$owner")
            .put("expires_at", System.currentTimeMillis() + 3_600_000)
            .toString().toByteArray(Charsets.UTF_8))
    }

    private fun seedInterruptedDelete(manager: SyncManager, id: String) {
        val db = manager.repo.helper.writableDatabase
        db.execSQL("insert into stroke_delete_tombstones(id,page_id,layer,revision,stroke_count,data,deleted_at,updated_at) values (?,?,?,?,?,?,?,?)",
            arrayOf(id, "$id-page", 0, 1, 1, byteArrayOf(9), 10L, 10L))
        db.execSQL("insert into outbox(table_name,row_id) values('stroke_batches',?)", arrayOf("$id-page"))
    }

    private fun assertQuarantined(manager: SyncManager, id: String) {
        val db = manager.repo.helper.readableDatabase
        assertTrue(db.rawQuery("select 1 from stroke_delete_tombstones where id=? and quarantined=1", arrayOf(id)).use { it.moveToFirst() })
        assertFalse(db.rawQuery("select 1 from outbox where table_name='stroke_batches' and row_id=?", arrayOf("$id-page")).use { it.moveToFirst() })
    }

    @Test
    fun legacyKeyReadDoesNotUpgradeFenceAndMigrationWaitsForRelease() {
        val manager = SyncManager(context, store)
        val expected = byteArrayOf(4, 5, 6, 7)
        syncPrefs.edit().putString("key", Base64.encodeToString(expected, Base64.NO_WRAP)).commit()
        val auth = manager.auth
        val readEntered = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val migrationDone = CountDownLatch(1)
        val migrationResult = AtomicReference<ByteArray?>()
        val migrationFailure = AtomicReference<Throwable?>()

        val reader = Thread {
            auth.withSyncReadOwnership {
                readEntered.countDown()
                check(releaseRead.await(2, TimeUnit.SECONDS))
            }
        }
        val migrator = Thread {
            check(readEntered.await(2, TimeUnit.SECONDS))
            try {
                migrationResult.set(manager.migrateLegacyKeyIfPresent())
            } catch (t: Throwable) {
                migrationFailure.set(t)
            } finally {
                migrationDone.countDown()
            }
        }
        reader.start()
        migrator.start()

        assertTrue(readEntered.await(2, TimeUnit.SECONDS))
        // key() performs a protected read only; it must not deadlock or upgrade the active read.
        assertNull(manager.key())
        assertFalse("legacy migration must wait for the fenced read", migrationDone.await(100, TimeUnit.MILLISECONDS))
        releaseRead.countDown()
        assertTrue(migrationDone.await(2, TimeUnit.SECONDS))
        assertNull(migrationFailure.get())
        assertArrayEquals(expected, migrationResult.get())
        assertFalse(syncPrefs.contains("key"))
        assertArrayEquals(expected, store.read(ProtectedSecretNames.CONTENT_KEY))
        reader.join(2_000)
        migrator.join(2_000)
    }
}
