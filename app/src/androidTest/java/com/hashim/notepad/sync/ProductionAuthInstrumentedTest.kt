package com.hashim.notepad.sync

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Explicitly invoked release gate; credentials are staged app-private, never compiled or logged. */
@RunWith(AndroidJUnit4::class)
class ProductionAuthInstrumentedTest {
    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun isolatedContext(): Context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int) =
            super.getSharedPreferences("final_release_live_auth_v1_$name", mode)
    }
    private fun credentials(): JSONObject {
        val file = File(base.filesDir, "release-test-auth.json")
        check(file.isFile) { "Authorized app-private auth fixture is required for this explicit live gate" }
        return JSONObject(file.readText())
    }
    private fun record(stage: String, checks: List<String>) {
        File(base.filesDir, "release-auth-$stage-result.json").writeText(
            JSONObject().put("pass", true).put("checks", org.json.JSONArray(checks))
                .put("credential_or_token_logged", false).put("production_notes_read", false).toString()
        )
    }

    @Test
    fun nativeSignInAndPersistProtectedSession() {
        check(SupabaseHttp.configured) { "Live client config is required" }
        val context = isolatedContext()
        context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("notepad.protected-secrets", Context.MODE_PRIVATE).edit().clear().commit()
        val auth = AuthManager(context)
        val input = credentials()
        try { auth.signIn(input.getString("email"), input.getString("password")) }
        catch (_: Exception) { fail("Live email sign-in did not complete; credentials are not logged") }
        assertNotNull("Live sign-in must create a protected session", auth.session.value)
        val current = requireNotNull(auth.session.value)
        assertTrue(current.userId.isNotBlank())
        assertTrue(current.accessToken.isNotBlank())
        val reopened = AuthManager(context)
        assertTrue("Native Keystore reopen must retain the same session", reopened.session.value == current)
        val metadata = context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE)
        assertFalse(metadata.contains("access"))
        assertFalse(metadata.contains("refresh"))
        val stored = context.getSharedPreferences("notepad.protected-secrets", Context.MODE_PRIVATE)
            .getString(ProtectedSecretNames.AUTH_SESSION, null)
        assertNotNull(stored)
        assertFalse("Protected preferences must not contain the access token", stored!!.contains(current.accessToken))
        record("sign-in", listOf("real AuthManager email sign-in", "native Android Keystore encrypted at rest", "session retained after manager reopen", "no legacy plaintext access/refresh"))
    }

    @Test
    fun nativeRestoreRefreshAndLocalSignOut() {
        val context = isolatedContext()
        val auth = AuthManager(context)
        val previous = requireNotNull(auth.session.value) { "Run sign-in stage before restarting only the QA app" }
        val secrets = AndroidKeystoreSecretStore(context)
        // Expire only this isolated fixture so the real token() refresh path executes.
        val protected = JSONObject(String(requireNotNull(secrets.read(ProtectedSecretNames.AUTH_SESSION)), Charsets.UTF_8))
        protected.put("expires_at", 0L)
        secrets.write(ProtectedSecretNames.AUTH_SESSION, protected.toString().toByteArray(Charsets.UTF_8))
        auth.reload()
        val refreshed = try { auth.token() } catch (_: Exception) {
            fail("Real token refresh failed; token values are not logged"); ""
        }
        assertTrue(refreshed.isNotBlank())
        assertTrue("Refresh must retain the same authenticated owner", auth.session.value?.userId == previous.userId)
        val reopened = AuthManager(context)
        assertTrue("Refreshed session must be durable", reopened.session.value == auth.session.value)
        val oldFence = auth.currentFence()
        auth.signOut()
        assertNull(auth.session.value)
        assertFalse(auth.isCurrent(oldFence))
        assertNull(AuthManager(context).session.value)
        assertNull(secrets.read(ProtectedSecretNames.AUTH_SESSION))
        record("restore", listOf("session restored after QA-only process restart", "actual refresh-token path", "refreshed native encrypted persistence", "local-session sign-out", "auth fence invalidated", "signed-out state remains after reopen"))
    }
}
