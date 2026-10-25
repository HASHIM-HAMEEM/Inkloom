package com.hashim.notepad.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local/JCE-only seam coverage. This intentionally does not claim Android Keystore,
 * authenticated RLS, or two-device evidence.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AccountSecuritySeamTest {
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var store: JceProtectedSecretStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("account-security-seam", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        store = JceProtectedSecretStore(prefs, ByteArray(32) { (it + 3).toByte() })
    }

    @Test
    fun protectedWriteIsReadableAndPlaintextLegacyCanBeRemovedAfterCommit() {
        val legacy = "legacy-token".toByteArray()
        val removed = AtomicBoolean(false)
        store.write(ProtectedSecretNames.AUTH_SESSION, legacy)
        assertArrayEquals(legacy, store.read(ProtectedSecretNames.AUTH_SESSION))
        check(prefs.edit().remove("legacy").commit())
        removed.set(true)
        assertTrue(removed.get())
        assertFalse(prefs.contains("legacy"))
    }

    @Test
    fun ownershipAndGlobalUuidConflictsAreClassifiedButUnrelated409IsNot() {
        assertTrue(SyncFailurePolicy.isOwnershipConflict(403, "row security policy"))
        assertTrue(SyncFailurePolicy.isOwnershipConflict(409, "global_uuid already exists"))
        assertFalse(SyncFailurePolicy.isOwnershipConflict(409, "validation conflict"))
    }

    @Test
    fun keystoreTemporarilyUnavailableKeepsLegacyBytesUntilProtectedMigrationCommits() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val authPrefs = context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE)
        authPrefs.edit().clear()
            .putString("uid", "migration-user")
            .putString("email", "migration@example.com")
            .putString("access", "legacy-access")
            .putString("refresh", "legacy-refresh")
            .putLong("exp", System.currentTimeMillis() + 3_600_000)
            .commit()
        val unavailable = TemporarilyUnavailableStore(store)

        val auth = AuthManager(context, unavailable)

        assertEquals(null, auth.session.value)
        assertEquals(AUTH_STORAGE_ERROR, auth.storageError.value)
        assertEquals("legacy-access", authPrefs.getString("access", null))
        assertEquals("legacy-refresh", authPrefs.getString("refresh", null))

        unavailable.ready = true
        auth.reload()

        assertEquals("migration-user", auth.session.value?.userId)
        assertEquals(null, auth.storageError.value)
        assertFalse(authPrefs.contains("access"))
        assertFalse(authPrefs.contains("refresh"))
        assertTrue(unavailable.read(ProtectedSecretNames.AUTH_SESSION)!!.isNotEmpty())
    }

    private class TemporarilyUnavailableStore(private val delegate: ProtectedSecretStore) : ProtectedSecretStore {
        var ready: Boolean = false

        private fun <T> whenReady(block: () -> T): T {
            check(ready) { "protected store unavailable" }
            return block()
        }

        override fun read(name: String): ByteArray? = whenReady { delegate.read(name) }
        override fun write(name: String, value: ByteArray) = whenReady { delegate.write(name, value) }
        override fun delete(name: String) = whenReady { delegate.delete(name) }
    }
}
