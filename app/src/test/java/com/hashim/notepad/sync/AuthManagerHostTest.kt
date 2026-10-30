package com.hashim.notepad.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Host coverage for the production AuthManager and protected-store seams. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AuthManagerHostTest {
    private lateinit var context: Context
    private lateinit var authPrefs: android.content.SharedPreferences
    private lateinit var protectedPrefs: android.content.SharedPreferences
    private lateinit var store: JceProtectedSecretStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        authPrefs = context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE)
        protectedPrefs = context.getSharedPreferences("auth-manager-host", Context.MODE_PRIVATE)
        authPrefs.edit().clear().commit()
        protectedPrefs.edit().clear().commit()
        store = JceProtectedSecretStore(protectedPrefs, ByteArray(32) { (it + 41).toByte() })
    }

    @Test
    fun legacyTokensAreMigratedBeforeAProtectedSessionIsPublished() {
        authPrefs.edit()
            .putString("uid", "legacy-owner")
            .putString("email", "legacy@example.test")
            .putString("access", "legacy-access")
            .putString("refresh", "legacy-refresh")
            .putLong("exp", System.currentTimeMillis() + 3_600_000)
            .commit()

        val auth = AuthManager(context, store)

        assertEquals("legacy-owner", auth.session.value?.userId)
        assertEquals("legacy-access", auth.session.value?.accessToken)
        assertFalse(authPrefs.contains("access"))
        assertFalse(authPrefs.contains("refresh"))
        assertTrue(store.read(ProtectedSecretNames.AUTH_SESSION)!!.isNotEmpty())
    }

    @Test
    fun incompleteLegacyRecordIsNotMigratedOrPublished() {
        authPrefs.edit()
            .putString("uid", "legacy-owner")
            .putString("access", "legacy-access")
            .commit()

        val auth = AuthManager(context, store)

        assertNull(auth.session.value)
        assertEquals(AUTH_STORAGE_ERROR, auth.storageError.value)
        assertEquals("legacy-access", authPrefs.getString("access", null))
        assertNull(store.read(ProtectedSecretNames.AUTH_SESSION))
    }

    @Test
    fun corruptProtectedSessionDoesNotFallBackToLegacyPlaintext() {
        authPrefs.edit()
            .putString("uid", "legacy-owner")
            .putString("access", "legacy-access")
            .putString("refresh", "legacy-refresh")
            .commit()
        store.write(ProtectedSecretNames.AUTH_SESSION, "not-json".toByteArray())

        val auth = AuthManager(context, store)

        assertNull(auth.session.value)
        assertEquals(AUTH_STORAGE_ERROR, auth.storageError.value)
        assertEquals("legacy-access", authPrefs.getString("access", null))
        assertEquals("legacy-refresh", authPrefs.getString("refresh", null))
    }

    @Test
    fun incompleteProtectedSessionIsRejectedAndCannotEnterTheFence() {
        store.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject()
                .put("user_id", "")
                .put("access_token", "access")
                .put("refresh_token", "refresh")
                .toString()
                .toByteArray(),
        )

        val auth = AuthManager(context, store)

        assertNull(auth.session.value)
        assertEquals(AUTH_STORAGE_ERROR, auth.storageError.value)
        assertTrue(runCatching { auth.currentFence() }.isFailure)
    }

    @Test
    fun blankCredentialsAndCallbackTokensAreRejectedBeforeNetworkUse() {
        val auth = AuthManager(context, store)

        assertTrue(runCatching { auth.signIn("  ", "") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { auth.signUp("  ", "") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { auth.resendSignUpConfirmation("  ") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { auth.completeEmailConfirmation("", "refresh", 3600) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { auth.completeEmailConfirmation("access", "", 3600) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { auth.completeEmailConfirmation("access", "refresh", -1) }.exceptionOrNull() is IllegalArgumentException)
    }
}
