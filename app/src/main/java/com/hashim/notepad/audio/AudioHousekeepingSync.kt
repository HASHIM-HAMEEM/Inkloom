package com.hashim.notepad.audio

import android.content.Context
import androidx.work.Data
import com.hashim.notepad.sync.AuthManager
import com.hashim.notepad.sync.SupabaseHttp
import com.hashim.notepad.sync.SupabaseHttp.orThrow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** Result of a server-side, owner-authenticated manifest registration. */
data class AudioManifestRegistrationResult(
    val registered: Boolean,
    val reason: String? = null,
)

data class AudioCleanupResult(
    val recordingIds: List<String>,
    val nextAfterId: String?,
    val pagesRead: Int,
    val complete: Boolean,
    val reason: String? = null,
)

/**
 * The sync track calls this after it has verified every local segment and uploaded its assets.
 * The RPC resolves asset IDs to owner-scoped storage names and writes only metadata/reference
 * rows. It cannot restore an object after an immutable GC tombstone and never performs deletion.
 */
object AudioHousekeepingSync {
    private const val DEFAULT_PAGE_SIZE = 50
    private const val MAX_PAGES = 4

    fun registerManifest(
        uid: String,
        token: String,
        recordingId: String,
        verifiedAssetIds: List<String>,
        deleted: Boolean,
        active: Boolean,
        updatedAt: Long,
    ): AudioManifestRegistrationResult {
        if (uid.isBlank() || token.isBlank() || recordingId.isBlank() || updatedAt <= 0L) {
            return AudioManifestRegistrationResult(false, "missing authenticated owner or metadata")
        }
        val ids = verifiedAssetIds.map { it.trim() }
        if (ids.isEmpty() || ids.any { runCatching { UUID.fromString(it) }.isFailure } || ids.toSet().size != ids.size) {
            return AudioManifestRegistrationResult(false, "incomplete or malformed encrypted audio manifest")
        }
        val body = JSONObject()
            .put("p_owner_id", uid)
            .put("p_recording_id", recordingId)
            .put("p_asset_ids", JSONArray(ids))
            .put("p_deleted", deleted)
            .put("p_active", active)
            .put("p_updated_at", Instant.ofEpochMilli(updatedAt).toString())
        return runCatching {
            val response = SupabaseHttp.json(
                "POST",
                "/rest/v1/rpc/audio_register_manifest",
                token,
                body.toString(),
            ).orThrow()
            if (response.text.trim().equals("true", ignoreCase = true)) {
                AudioManifestRegistrationResult(true)
            } else {
                AudioManifestRegistrationResult(false, "server rejected owner or manifest metadata")
            }
        }.getOrElse { error ->
            AudioManifestRegistrationResult(false, error.message?.take(240) ?: "network or schema failure")
        }
    }

    /** AuthManager overload prevents callers from pairing one account's UID with another token. */
    fun registerManifest(
        auth: AuthManager,
        recordingId: String,
        verifiedAssetIds: List<String>,
        deleted: Boolean,
        active: Boolean,
        updatedAt: Long,
    ): AudioManifestRegistrationResult {
        val session = auth.session.value ?: return AudioManifestRegistrationResult(false, "not authenticated")
        return runCatching {
            registerManifest(session.userId, auth.token(), recordingId, verifiedAssetIds, deleted, active, updatedAt)
        }.getOrElse { error -> AudioManifestRegistrationResult(false, error.message?.take(240) ?: "authentication failure") }
    }

    /**
     * Bounded, read-only cleanup planning. It fetches at most [maxPages] deterministic pages;
     * object deletion is intentionally absent until a future parent implementation revalidates
     * the lease, exact object name, account generation, and tombstone transaction.
     */
    fun cleanDeletedAudio(
        uid: String,
        token: String,
        maxPages: Int = MAX_PAGES,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): AudioCleanupResult {
        if (uid.isBlank() || token.isBlank()) return AudioCleanupResult(emptyList(), null, 0, false, "not authenticated")
        val pages = maxPages.coerceIn(1, MAX_PAGES)
        val size = pageSize.coerceIn(1, 500)
        val ids = ArrayList<String>()
        var after: String? = null
        var pagesRead = 0
        return try {
            while (pagesRead < pages) {
                val body = JSONObject()
                    .put("p_after_id", after ?: JSONObject.NULL)
                    .put("p_limit", size)
                    .put("p_retention", "7 days")
                val response = SupabaseHttp.json(
                    "POST",
                    "/rest/v1/rpc/audio_housekeeping_page",
                    token,
                    body.toString(),
                ).orThrow()
                val rows = JSONArray(response.text)
                pagesRead++
                if (rows.length() == 0) return AudioCleanupResult(ids, after, pagesRead, true)
                var pageLast: String? = null
                for (i in 0 until rows.length()) {
                    val id = rows.getJSONObject(i).optString("recording_id").takeIf { it.isNotBlank() }
                        ?: return AudioCleanupResult(ids, after, pagesRead, false, "malformed server candidate")
                    ids += id
                    pageLast = id
                }
                after = pageLast
                if (rows.length() < size) return AudioCleanupResult(ids, after, pagesRead, true)
            }
            AudioCleanupResult(ids, after, pagesRead, false, "bounded cleanup page limit reached")
        } catch (error: Throwable) {
            AudioCleanupResult(ids, after, pagesRead, false, error.message?.take(240) ?: "network or schema failure")
        }
    }

    fun cleanDeletedAudio(auth: AuthManager, maxPages: Int = MAX_PAGES, pageSize: Int = DEFAULT_PAGE_SIZE): AudioCleanupResult {
        val session = auth.session.value ?: return AudioCleanupResult(emptyList(), null, 0, false, "not authenticated")
        return runCatching { cleanDeletedAudio(session.userId, auth.token(), maxPages, pageSize) }
            .getOrElse { error -> AudioCleanupResult(emptyList(), null, 0, false, error.message?.take(240) ?: "authentication failure") }
    }

    /** Exact parent hook for enqueueing a WorkManager plan; the worker has no delete capability. */
    fun enqueueCleanup(context: Context, input: Data): java.util.UUID = AudioHousekeepingWorker.enqueue(context, input)
}
