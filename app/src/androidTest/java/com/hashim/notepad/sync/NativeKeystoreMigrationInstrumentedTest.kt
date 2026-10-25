package com.hashim.notepad.sync

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Native API 29+ proof for the production Android Keystore-backed session store. */
@RunWith(AndroidJUnit4::class)
class NativeKeystoreMigrationInstrumentedTest {
    private lateinit var context: Context
    private lateinit var authPrefs: android.content.SharedPreferences
    private lateinit var protectedPrefs: android.content.SharedPreferences

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        authPrefs = context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE)
        protectedPrefs = context.getSharedPreferences("notepad.protected-secrets", Context.MODE_PRIVATE)
        authPrefs.edit().clear().commit()
        protectedPrefs.edit().clear().commit()
    }

    @After
    fun tearDown() {
        authPrefs.edit().clear().commit()
        protectedPrefs.edit().clear().commit()
    }

    @Test
    fun nativeKeystoreMigratesReadsAfterReopenAndClassifiesCorruptProtectedBytes() {
        authPrefs.edit()
            .putString("uid", "native-user")
            .putString("email", "native@example.com")
            .putString("access", "native-access")
            .putString("refresh", "native-refresh")
            .putLong("exp", System.currentTimeMillis() + 3_600_000)
            .commit()

        val first = AuthManager(context)
        assertEquals("native-user", first.session.value?.userId)
        assertFalse(authPrefs.contains("access"))
        assertFalse(authPrefs.contains("refresh"))
        assertNotNull(protectedPrefs.getString(ProtectedSecretNames.AUTH_SESSION, null))

        val reopened = AuthManager(context)
        assertEquals("native-user", reopened.session.value?.userId)
        assertEquals("native-access", reopened.session.value?.accessToken)

        // Simulate a protected-record failure without touching the legacy plaintext namespace.
        protectedPrefs.edit().putString(
            ProtectedSecretNames.AUTH_SESSION,
            Base64.encodeToString(byteArrayOf(1, 2, 3), Base64.NO_WRAP),
        ).commit()
        val failed = AuthManager(context)
        assertEquals(null, failed.session.value)
        assertEquals(AUTH_STORAGE_ERROR, failed.storageError.value)
        assertTrue(failed.session.value == null)
    }
}
