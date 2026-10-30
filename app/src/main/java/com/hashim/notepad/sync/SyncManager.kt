package com.hashim.notepad.sync

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hashim.notepad.CrashLoopGuard
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.sync.SupabaseHttp.orThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class SyncState { DISABLED, SIGNED_OUT, NEEDS_KEY, IDLE, SYNCING, ERROR, OFFLINE }

enum class SyncDelivery { UP_TO_DATE, PENDING, OFFLINE, FAILED }

data class SyncStatus(val state: SyncState, val message: String? = null, val lastSyncAt: Long = 0, val pending: Int = 0) {
    /** Distinguishes queued local edits from an offline transport or a failed server attempt. */
    val delivery: SyncDelivery
        get() = when {
            state == SyncState.OFFLINE -> SyncDelivery.OFFLINE
            state == SyncState.ERROR -> SyncDelivery.FAILED
            pending > 0 -> SyncDelivery.PENDING
            else -> SyncDelivery.UP_TO_DATE
	}
}

data class SyncConflictSummary(
    val tableName: String,
    val rowId: String,
    val remoteVersion: Long,
    val localFingerprint: String,
    val originalDevice: String,
)

/** Process-wide owner of auth, encryption key and scheduling; the UI observes [status]. */
class SyncManager internal constructor(
    context: Context,
    secretStore: ProtectedSecretStore? = null,
) {
    // The singleton is process-wide; keep only the application context, never an Activity.
    private val context: Context = context.applicationContext
    private val secrets: ProtectedSecretStore = secretStore ?: AndroidKeystoreSecretStore(this.context)
    val auth = AuthManager(this.context, secrets)
    val repo = NotePadRepository.get(this.context)
    private val prefs = this.context.getSharedPreferences("notepad.sync", Context.MODE_PRIVATE)
    private val engine = SyncEngine(this.context, repo, auth) { key() }
    private val mutex = Mutex()
    private val _status = MutableStateFlow(SyncStatus(SyncState.DISABLED))
    val status: StateFlow<SyncStatus> = _status
    private val _conflicts = MutableStateFlow<List<SyncConflictSummary>>(emptyList())
    val conflicts: StateFlow<List<SyncConflictSummary>> = _conflicts
    private val _audioCleanupEnabled = MutableStateFlow(prefs.getBoolean(audioCleanupPreferenceKey(), false))
    val audioCleanupEnabled: StateFlow<Boolean> = _audioCleanupEnabled

    private fun audioCleanupPreferenceKey(): String = "audio_cleanup_enabled:${auth.session.value?.userId.orEmpty()}"

    fun setAudioCleanupEnabled(enabled: Boolean) {
        check(auth.session.value != null) { "Connect an account first" }
        prefs.edit().putBoolean(audioCleanupPreferenceKey(), enabled).apply()
        _audioCleanupEnabled.value = enabled
    }

    /** Owner-authenticated cloud-only cleanup; sync is completed before any candidate is considered. */
    suspend fun cleanupAudioStorage(): com.hashim.notepad.audio.AudioStorageCleanupResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val uid = auth.session.value?.userId ?: throw IllegalStateException("Sign in first")
            check(key() != null) { "Unlock sync first" }
            engine.sync()
            check(engine.pendingCount() == 0) { "Finish syncing pending edits before cleanup" }
            val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            com.hashim.notepad.audio.AudioStorageCleaner().clean(uid, { auth.token() }, {
                job?.isActive != false && auth.session.value?.userId == uid
            })
        }
    }

    /** Whether the account already has a passphrase (set on another device). null until checked. */
    private val _passphraseOnServer = MutableStateFlow<Boolean?>(null)
    val passphraseOnServer: StateFlow<Boolean?> = _passphraseOnServer

    suspend fun checkPassphraseOnServer(): Boolean? = withContext(Dispatchers.IO) {
        val session = auth.session.value ?: return@withContext null
        runCatching {
            val token = auth.token()
            val fence = auth.currentFence()
            val result = JSONArray(SupabaseHttp.json("GET", "/rest/v1/device_keys?user_id=eq.${fence.userId}&kdf_salt=not.is.null&select=device_id&limit=1", token).orThrow().text).length() > 0
            auth.requireCurrent(fence)
            result
        }.getOrNull().also { result ->
            // A response for an account that was replaced while the request was in flight must
            // never repopulate the next owner's UI state.
            if (result != null && auth.session.value?.userId == session.userId) _passphraseOnServer.value = result
        }
    }

    init {
        repo.onLocalChange = { if (auth.session.value != null && key() != null) requestSync(delayMs = 4_000) }
        // Auth storage and SQLite cannot share one transaction. An old sync UID is an unfinished
        // transition marker: reconcile it before exposing a key or scheduling any sync on restart.
        val ownerReady = runCatching {
            val uid = auth.session.value?.userId
            if (uid != null && uid != prefs.getString("uid", null)) onSignedIn(prefs.getString("uid", null))
        }.isSuccess
        if (ownerReady) runCatching { migrateLegacyKeyIfPresent() }
        refreshStatus()
        if (ownerReady && auth.session.value != null) schedulePeriodic()
    }

    fun key(): ByteArray? {
        // Reads are intentionally side-effect-free. In particular, this method is called from
        // fenced sync-read sections; it must never attempt a read-to-write lock upgrade.
        val uid = auth.session.value?.userId
        if (uid != null && uid != prefs.getString("uid", null)) return null
        return secrets.read(ProtectedSecretNames.CONTENT_KEY)
    }

    /** Migrates the old preference key without exposing it to a sync pass after a failed write. */
    internal fun migrateLegacyKeyIfPresent(): ByteArray? {
        if (!prefs.contains("key")) return key()
        return auth.withSyncWriteOwnership {
            val legacy = prefs.getString("key", null) ?: return@withSyncWriteOwnership key()
            val decoded = Base64.decode(legacy, Base64.NO_WRAP)
            secrets.read(ProtectedSecretNames.CONTENT_KEY)?.also {
                check(prefs.edit().remove("key").commit()) { "Could not remove legacy content key" }
            } ?: run {
                secrets.write(ProtectedSecretNames.CONTENT_KEY, decoded)
                check(prefs.edit().remove("key").commit()) { "Could not remove legacy content key" }
                decoded
            }
        }
    }
    private val installId: String get() = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }

    /**
     * device_keys.device_id is the table's primary key and rows are RLS-scoped per user, so a device that previously
     * synced another account must not reuse its id: the upsert would try to UPDATE the other user's row and fail with
     * 403. The id is therefore derived per (install, account).
     */
    private fun deviceIdFor(userId: String): String = deviceIdFor(installId, userId)

    private fun refreshStatus(message: String? = null) {
        val base = when {
            !SupabaseHttp.configured -> SyncState.DISABLED
            auth.session.value == null -> SyncState.SIGNED_OUT
            auth.session.value?.userId != prefs.getString("uid", null) -> SyncState.ERROR
            key() == null -> SyncState.NEEDS_KEY
            else -> SyncState.IDLE
        }
        val shown = message ?: when {
            base == SyncState.ERROR -> "Account ownership could not be restored safely. Try signing in again; local recovery data is preserved."
            base == SyncState.IDLE && !CrashLoopGuard.autoSyncAllowed -> PAUSED_MESSAGE
            else -> null
        }
        _status.value = SyncStatus(base, shown, prefs.getLong("last_sync", 0), runCatching { engine.pendingCount() }.getOrDefault(0))
    }

    suspend fun refreshConflicts() = withContext(Dispatchers.IO) {
        mutex.withLock { refreshConflictsLocked() }
    }

    suspend fun keepLocalConflict(conflict: SyncConflictSummary): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val uid = auth.session.value?.userId ?: throw IllegalStateException("Sign in first")
            val result = engine.keepLocal(conflict.tableName, conflict.rowId, conflict.remoteVersion, conflict.localFingerprint)
            check(auth.session.value?.userId == uid) { "Account changed while resolving the conflict" }
            refreshConflictsLocked()
            result.message ?: "Kept this device's version."
        }
    }

    suspend fun useCloudConflict(conflict: SyncConflictSummary): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val uid = auth.session.value?.userId ?: throw IllegalStateException("Sign in first")
            val result = engine.useCloud(conflict.tableName, conflict.rowId, conflict.remoteVersion, conflict.localFingerprint)
            check(auth.session.value?.userId == uid) { "Account changed while resolving the conflict" }
            refreshConflictsLocked()
            result.message ?: "Used the retained cloud version."
        }
    }

    private fun refreshConflictsLocked() {
        val uid = auth.session.value?.userId
        _conflicts.value = if (uid == null || key() == null) emptyList() else engine.pendingConflicts(uid).map {
            SyncConflictSummary(it.tableName, it.rowId, it.remoteVersion, it.localFingerprint, it.originalDevice)
        }
    }

    suspend fun signIn(email: String, password: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val previous = prefs.getString("uid", null)
            auth.signIn(email.trim(), password)
            onSignedIn(previous)
        }
    }

    /** Returns a message when the account still needs e-mail confirmation. */
    suspend fun signUp(email: String, password: String): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val previous = prefs.getString("uid", null)
            val msg = auth.signUp(email.trim(), password)
            if (msg == null) onSignedIn(previous)
            msg
        }
    }

    suspend fun resendSignUpConfirmation(email: String) = withContext(Dispatchers.IO) {
        auth.resendSignUpConfirmation(email)
    }

    suspend fun completeEmailConfirmation(accessToken: String, refreshToken: String, expiresIn: Long) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val previous = prefs.getString("uid", null)
            auth.completeEmailConfirmation(accessToken, refreshToken, expiresIn)
            onSignedIn(previous)
        }
    }

    internal fun onSignedIn(previousUid: String?) {
        val uid = auth.session.value?.userId
        if (uid != previousUid || uid != prefs.getString("uid", null)) {
            _passphraseOnServer.value = null
            auth.withSyncWriteOwnership {
                check(auth.session.value?.userId == uid) { "Account changed during ownership reconciliation" }
                val db = repo.helper.writableDatabase
                db.beginTransaction()
                try {
                    // Preserve bytes, but make them ineligible before changing the durable owner.
                    db.execSQL("update stroke_delete_tombstones set quarantined = 1")
                    // Object-storage keys are owner-scoped. Local notes intentionally remain
                    // available for re-upload under the new account, but retaining an old
                    // account's storage_key would publish the new owner's manifest against the
                    // old owner's object path (and can make a later pull read the wrong object).
                    db.execSQL("update assets set storage_key = null where storage_key is not null")
                    engine.resetWatermarks(uid)
                    db.execSQL("delete from outbox")
                    for (t in SyncEngine.TABLES) db.execSQL(
                        when (t) {
                            "stroke_batches", "recognition" -> "insert or ignore into outbox(table_name, row_id) select distinct '$t', page_id from $t"
                            "ink_timestamps" -> "insert or ignore into outbox(table_name, row_id) select '$t', recording_id || ':' || page_id || ':' || item_kind || ':' || item_key from $t"
                            else -> "insert or ignore into outbox(table_name, row_id) select '$t', id from $t"
                        }
                    )
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                // Mark completion last. A failure/crash before this commit leaves the old UID,
                // so startup repeats the idempotent quarantine and refuses the previous key.
                secrets.delete(ProtectedSecretNames.CONTENT_KEY)
                check(prefs.edit().remove("key").putString("uid", uid).putLong("last_sync", 0L).commit())
            }
        }
        _audioCleanupEnabled.value = prefs.getBoolean(audioCleanupPreferenceKey(), false)
        _conflicts.value = emptyList()
        schedulePeriodic()
        refreshStatus()
        if (key() != null) requestSync(0)
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        mutex.withLock {
            auth.signOut()
            _passphraseOnServer.value = null
            auth.withSyncWriteOwnership {
                secrets.delete(ProtectedSecretNames.CONTENT_KEY)
                check(prefs.edit().remove("key").commit())
            }
            WorkManager.getInstance(context).cancelUniqueWork(ONCE)
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
            refreshStatus()
        }
    }

    /**
     * Derives the account key from the passphrase. The first device publishes salt + key-check to `device_keys`;
     * later devices must produce the same key or the passphrase is rejected.
     */
    suspend fun setPassphrase(passphrase: String): Unit = withContext(Dispatchers.IO) {
        val session = auth.session.value ?: throw IllegalStateException("Sign in first")
        check(session.userId == prefs.getString("uid", null)) { "Finish account ownership recovery before unlocking sync" }
        require(passphrase.length >= 8) { "Passphrase must be at least 8 characters" }
        val token = auth.token()
        // token() may refresh the session. Capture the resulting owner/token generation and
        // refuse to publish a key derived for this account after a concurrent transition.
        val fence = auth.currentFence()
        check(fence.userId == session.userId) { "Account changed while preparing sync unlock" }
        val existing = JSONArray(SupabaseHttp.json("GET", "/rest/v1/device_keys?user_id=eq.${session.userId}&kdf_salt=not.is.null&select=kdf_salt,key_check&limit=1", token).orThrow().text)
        val salt: ByteArray
        val k: ByteArray
        if (existing.length() > 0) {
            val row = existing.getJSONObject(0)
            salt = SyncEngine.unhex(row.getString("kdf_salt"))
            k = Crypto.deriveKey(passphrase.toCharArray(), salt)
            if (!Crypto.verifyKey(k, SyncEngine.unhex(row.getString("key_check")))) throw IllegalArgumentException("Wrong passphrase. This account already has one, set on your first device — enter that same passphrase.")
        } else {
            salt = Crypto.randomBytes(16)
            k = Crypto.deriveKey(passphrase.toCharArray(), salt)
        }
        val row = JSONObject().put("device_id", deviceIdFor(session.userId)).put("user_id", session.userId).put("name", android.os.Build.MODEL ?: "Android")
            .put("public_key", SyncEngine.hex(ByteArray(0))).put("kdf_salt", SyncEngine.hex(salt)).put("key_check", SyncEngine.hex(Crypto.keyCheck(k)))
            .put("last_seen_at", SyncEngine.iso(System.currentTimeMillis()))
        auth.requireCurrent(fence)
        SupabaseHttp.json("POST", "/rest/v1/device_keys?on_conflict=device_id", token, JSONArray().put(row).toString(), mapOf("Prefer" to "resolution=merge-duplicates,return=minimal")).orThrow()
        auth.withSyncWriteOwnership {
            auth.requireCurrent(fence)
            secrets.write(ProtectedSecretNames.CONTENT_KEY, k)
            check(prefs.edit().remove("key").commit()) { "Could not remove legacy content key" }
        }
        refreshStatus()
        requestSync(0)
    }

    /**
     * Debounced change requests keep an already queued/running pass (REPLACE used to cancel the in-flight pass on
     * every stroke, so sync never finished while the user kept writing); [syncNow] re-checks the outbox afterwards.
     * Explicit requests (sign-in, "Sync now", app start) still replace a stale queued one.
     */
    fun requestSync(delayMs: Long = 0, coalesce: Boolean = delayMs > 0) {
        // After repeated crashes during sync, background passes wait until the user explicitly taps Sync now.
        if (!CrashLoopGuard.autoSyncAllowed) { refreshStatus(); return }
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .build()
        val policy = if (coalesce) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE
        WorkManager.getInstance(context).enqueueUniqueWork(ONCE, policy, req)
    }

    private fun schedulePeriodic() {
        val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Runs one sync pass; returns false when it should be retried later. */
    suspend fun syncNow(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (auth.session.value == null || key() == null) { refreshStatus(); return@withLock true }
            _status.value = _status.value.copy(state = SyncState.SYNCING, message = null)
            CrashLoopGuard.onSyncStarted()
            try {
                var r = engine.sync()
                var pushed = r.pushed
                var pulled = r.pulled
                // Writes that landed while this pass ran are picked up now instead of waiting for the next trigger.
                var extraPasses = 0
                while (engine.pendingCount() > 0 && extraPasses < 3) {
                    kotlinx.coroutines.delay(1_500)
                    r = engine.sync()
                    pushed += r.pushed
                    pulled += r.pulled
                    extraPasses++
                }
                if (_audioCleanupEnabled.value && engine.pendingCount() == 0) {
                    val uid = auth.session.value?.userId
                    val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                    if (uid != null) {
                        val cleanup = com.hashim.notepad.audio.AudioStorageCleaner().clean(uid, { auth.token() }, {
                            job?.isActive != false && auth.session.value?.userId == uid
                        }, maxRecordings = 5)
                        if (!cleanup.complete) Log.i(TAG, "Audio cleanup deferred: ${cleanup.message.orEmpty()}")
                    }
                }
                prefs.edit().putLong("last_sync", System.currentTimeMillis()).apply()
                refreshStatus(buildString {
                    append("Pushed $pushed, pulled $pulled")
                    if (r.retainedConflicts > 0) append(" · ${r.retainedConflicts} item(s) were refused by account ownership rules and remain queued")
                })
                refreshConflictsLocked()
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                refreshStatus()
                throw e
            } catch (e: AccountTransitionException) {
                _status.value = SyncStatus(SyncState.ERROR, "Sync paused because the account or encryption key changed. Review the pending changes before reconnecting.", prefs.getLong("last_sync", 0), pendingOrZero())
                true
            } catch (e: HttpException) {
                _status.value = _status.value.copy(state = SyncState.ERROR, message = "Sync failed (HTTP ${e.code}). Check your account and server configuration.")
                !SyncFailurePolicy.shouldRetryHttp(e.code)
            } catch (e: java.io.IOException) {
                Log.w(TAG, "sync offline/failed", e)
                _status.value = SyncStatus(SyncState.OFFLINE, "Offline — changes are kept on this device and sent when you're back online.", prefs.getLong("last_sync", 0), pendingOrZero())
                false
            } catch (e: Exception) {
                Log.e(TAG, "sync error", e)
                if (auth.session.value == null) {
                    refreshStatus(e.message)
                    return@withLock true
                }
                _status.value = SyncStatus(SyncState.ERROR, e.message ?: e.toString(), prefs.getLong("last_sync", 0), pendingOrZero())
                e !is IllegalStateException
            } catch (e: OutOfMemoryError) {
                // A very large file can exhaust the heap; report it instead of letting it end the process.
                Log.e(TAG, "sync ran out of memory", e)
                _status.value = SyncStatus(SyncState.ERROR, "Sync stopped: a file was too large for this device's memory. Your notes are safe on this device.", prefs.getLong("last_sync", 0), pendingOrZero())
                true
            } finally {
                CrashLoopGuard.onSyncFinished()
            }
        }
    }

    suspend fun refreshPageInkRecovery(pageId: String): Int = withContext(Dispatchers.IO) {
        mutex.withLock { engine.refreshPageInkRecovery(pageId) }
    }

    private fun pendingOrZero(): Int = runCatching { engine.pendingCount() }.getOrDefault(0)

    companion object {
        const val PAUSED_MESSAGE = "Automatic sync is paused because NotePad closed unexpectedly. Tap Sync now to try again."
        fun deviceIdFor(installId: String, userId: String): String =
            UUID.nameUUIDFromBytes("$installId:$userId".toByteArray(Charsets.UTF_8)).toString()

        private const val TAG = "SyncManager"
        private const val ONCE = "notepad.sync.once"
        private const val PERIODIC = "notepad.sync.periodic"
        @Volatile private var instance: SyncManager? = null
        fun get(context: Context): SyncManager = instance ?: synchronized(this) { instance ?: SyncManager(context.applicationContext).also { instance = it } }
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val manager = SyncManager.get(applicationContext)
        if (!CrashLoopGuard.autoSyncAllowed) return Result.success()
        val finished = manager.syncNow()
        return when {
            !finished && runAttemptCount < 5 -> Result.retry()
            !finished || manager.status.value.state == SyncState.ERROR -> Result.failure()
            else -> Result.success()
        }
    }
}
