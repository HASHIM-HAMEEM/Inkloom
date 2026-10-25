package com.hashim.notepad.sync

import android.content.Context
import com.hashim.notepad.sync.SupabaseHttp.orThrow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/** Credentials captured by one sync pass; any session/key transition invalidates the fence. */
data class AuthFence(val userId: String, val accessToken: String, val generation: Long)

class AccountTransitionException(message: String = "Sync stopped because the account or encryption key changed") : IllegalStateException(message)

data class Session(val userId: String, val email: String, val accessToken: String, val refreshToken: String, val expiresAt: Long)

private const val PENDING_CONFIRMATION_EMAIL = "pending_confirmation_email"
const val AUTH_STORAGE_ERROR = "Secure account storage is temporarily unavailable. Your account is safe; try again."

/** Supabase GoTrue email/password sessions. Tokens are Keystore-protected at rest. */
class AuthManager(
    context: Context,
    private val secrets: ProtectedSecretStore = AndroidKeystoreSecretStore(context),
) {
    private val prefs = context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE)
    private val _storageError = MutableStateFlow<String?>(null)
    val storageError: StateFlow<String?> = _storageError
    private val _session = MutableStateFlow(load())
    val session: StateFlow<Session?> = _session
    val pendingConfirmationEmail: String? get() = prefs.getString(PENDING_CONFIRMATION_EMAIL, null)
    private val lock = Any()
    private val generation = AtomicLong(0)

    private fun decodeProtected(bytes: ByteArray): Session {
        val o = JSONObject(String(bytes, Charsets.UTF_8))
        return Session(
            userId = o.getString("user_id"),
            email = o.optString("email"),
            accessToken = o.getString("access_token"),
            refreshToken = o.optString("refresh_token"),
            expiresAt = o.optLong("expires_at", 0),
        )
    }

    private fun load(): Session? {
        return try {
            secrets.read(ProtectedSecretNames.AUTH_SESSION)?.let {
                val loaded = decodeProtected(it)
                if (prefs.contains("access") || prefs.contains("refresh")) {
                    check(prefs.edit().remove("access").remove("refresh").commit()) { "Could not remove stale auth tokens" }
                }
                _storageError.value = null
                return loaded
            }
            val uid = prefs.getString("uid", null)
            val access = prefs.getString("access", null).orEmpty()
            val refresh = prefs.getString("refresh", null).orEmpty()
            if (uid == null || access.isBlank()) {
                _storageError.value = null
                return null
            }
            // One-way migration: write the complete token record durably first, then remove legacy plaintext.
            // If the protected store is unavailable, this block throws before the plaintext is touched.
            val migrated = Session(uid, prefs.getString("email", "") ?: "", access, refresh, prefs.getLong("exp", 0))
            secrets.write(ProtectedSecretNames.AUTH_SESSION, sessionJson(migrated).toByteArray(Charsets.UTF_8))
            check(prefs.edit().remove("access").remove("refresh").commit()) { "Could not remove legacy auth tokens" }
            _storageError.value = null
            migrated
        } catch (_: Exception) {
            // A Keystore can be temporarily unavailable during boot, restore, or lock-screen transitions.
            // Do not fall back to plaintext or erase it: remain signed out until a protected retry succeeds.
            _storageError.value = AUTH_STORAGE_ERROR
            null
        }
    }

    /** Re-attempts protected-session read/migration after a transient Keystore/storage failure. */
    @Synchronized
    fun reload() {
        val previous = _session.value
        val next = load()
        if (previous != next) generation.incrementAndGet()
        _session.value = next
    }

    private fun sessionJson(s: Session) = JSONObject()
        .put("user_id", s.userId)
        .put("email", s.email)
        .put("access_token", s.accessToken)
        .put("refresh_token", s.refreshToken)
        .put("expires_at", s.expiresAt)
        .toString()

    private fun store(s: Session?) {
        try {
            if (s == null) {
                // Never clear the visible session before the protected record is durably removed.
                secrets.delete(ProtectedSecretNames.AUTH_SESSION)
                check(prefs.edit().clear().commit()) { "Could not clear account metadata" }
            } else {
                // Protected write precedes metadata commit; a failed protected write cannot fall back to plaintext.
                secrets.write(ProtectedSecretNames.AUTH_SESSION, sessionJson(s).toByteArray(Charsets.UTF_8))
                check(prefs.edit().putString("uid", s.userId).putString("email", s.email).putLong("exp", s.expiresAt).commit()) {
                    "Could not durably store account metadata"
                }
            }
            _storageError.value = null
        } catch (e: Exception) {
            _storageError.value = AUTH_STORAGE_ERROR
            throw IllegalStateException(AUTH_STORAGE_ERROR, e)
        }
        generation.incrementAndGet()
        _session.value = s
    }

    fun currentFence(): AuthFence = _session.value?.let { AuthFence(it.userId, it.accessToken, generation.get()) }
        ?: throw IllegalStateException("Not signed in")

    fun isCurrent(fence: AuthFence): Boolean {
        val current = _session.value ?: return false
        return current.userId == fence.userId && current.accessToken == fence.accessToken && generation.get() == fence.generation
    }

    fun requireCurrent(fence: AuthFence) {
        if (!isCurrent(fence)) throw AccountTransitionException()
    }

    private fun parse(json: String, fallbackEmail: String): Session {
        val o = JSONObject(json)
        val user = o.optJSONObject("user")
        val expiresIn = o.optLong("expires_in", 3600)
        return Session(
            userId = user?.optString("id") ?: "",
            email = user?.optString("email")?.takeIf { it.isNotEmpty() } ?: fallbackEmail,
            accessToken = o.getString("access_token"),
            refreshToken = o.optString("refresh_token"),
            expiresAt = System.currentTimeMillis() + expiresIn * 1000,
        )
    }

    private fun body(email: String, password: String) = JSONObject().put("email", email).put("password", password).toString()

    /** Returns null on success, or a user-facing message when email confirmation is pending. */
    fun signUp(email: String, password: String): String? {
        val cleanEmail = email.trim()
        val r = SupabaseHttp.json("POST", "/auth/v1/signup?redirect_to=notepad%3A%2F%2Fauth-callback", null, body(cleanEmail, password)).orThrow()
        val o = JSONObject(r.text)
        if (!o.has("access_token")) {
            check(prefs.edit().putString(PENDING_CONFIRMATION_EMAIL, cleanEmail).commit())
            return "Check your email and tap the link — it opens NotePad"
        }
        store(parse(r.text, cleanEmail))
        check(prefs.edit().remove(PENDING_CONFIRMATION_EMAIL).commit())
        return null
    }

    fun resendSignUpConfirmation(email: String) {
        val cleanEmail = email.trim()
        val json = JSONObject().put("type", "signup").put("email", cleanEmail).toString()
        SupabaseHttp.json("POST", "/auth/v1/resend?redirect_to=notepad%3A%2F%2Fauth-callback", null, json).orThrow()
        check(prefs.edit().putString(PENDING_CONFIRMATION_EMAIL, cleanEmail).commit())
    }

    fun completeEmailConfirmation(accessToken: String, refreshToken: String, expiresIn: Long) {
        val user = JSONObject(SupabaseHttp.json("GET", "/auth/v1/user", accessToken).orThrow().text)
        val userId = user.optString("id").takeIf { it.isNotBlank() } ?: throw IllegalStateException("The confirmation link did not return a user")
        val email = user.optString("email").takeIf { it.isNotBlank() } ?: pendingConfirmationEmail.orEmpty()
        store(Session(userId, email, accessToken, refreshToken, System.currentTimeMillis() + expiresIn.coerceAtLeast(0) * 1000))
        check(prefs.edit().remove(PENDING_CONFIRMATION_EMAIL).commit())
    }

    fun signIn(email: String, password: String) {
        val r = SupabaseHttp.json("POST", "/auth/v1/token?grant_type=password", null, body(email, password))
        if (!r.ok) {
            val msg = runCatching { JSONObject(r.text).let { it.optString("error_description").ifEmpty { it.optString("msg").ifEmpty { it.optString("message") } } } }.getOrNull()
            throw HttpException(r.code, msg?.ifEmpty { null } ?: r.text.take(200))
        }
        store(parse(r.text, email))
        check(prefs.edit().remove(PENDING_CONFIRMATION_EMAIL).commit())
    }

    fun signOut() {
        val s = _session.value
        store(null)
        if (s != null) runCatching { SupabaseHttp.json("POST", "/auth/v1/logout", s.accessToken) }
    }

    /** A valid access token, refreshing first when it expires within a minute. */
    fun token(): String {
        val s = _session.value ?: throw IllegalStateException("Not signed in")
        if (s.expiresAt - System.currentTimeMillis() > 60_000) return s.accessToken
        synchronized(lock) {
            val cur = _session.value ?: throw IllegalStateException("Not signed in")
            if (cur.expiresAt - System.currentTimeMillis() > 60_000) return cur.accessToken
            val r = SupabaseHttp.json("POST", "/auth/v1/token?grant_type=refresh_token", null, JSONObject().put("refresh_token", cur.refreshToken).toString())
            if (SyncFailurePolicy.shouldClearSession(r.code)) {
                store(null)
                throw IllegalStateException("Session expired. Add your sync account again; your local notes are safe.")
            }
            r.orThrow()
            val next = parse(r.text, cur.email).let { if (it.userId.isEmpty()) it.copy(userId = cur.userId) else it }
            store(next)
            return next.accessToken
        }
    }
}
