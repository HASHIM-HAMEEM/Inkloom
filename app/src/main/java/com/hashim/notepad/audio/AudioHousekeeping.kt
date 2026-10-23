package com.hashim.notepad.audio

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Snapshot supplied by the parent sync layer; incomplete state must never produce a plan. */
data class AudioHousekeepingState(
    val schemaReady: Boolean,
    val manifestReady: Boolean,
    val referencesComplete: Boolean,
    val authenticatedOwner: Boolean,
    val accountGeneration: String,
)

data class AudioHousekeepingCandidate(
    val recordingId: String,
    val ownerId: String,
    val deletedAtMs: Long,
    val active: Boolean,
    val shared: Boolean,
    val referenced: Boolean,
    val manifestComplete: Boolean,
)

data class AudioHousekeepingPlan(val recordingIds: List<String>, val nextAfterId: String?)

object AudioHousekeepingPlanner {
    const val DEFAULT_RETENTION_MS = 7L * 24 * 60 * 60 * 1_000
    const val DEFAULT_PAGE_SIZE = 50

    fun page(
        state: AudioHousekeepingState,
        ownerId: String,
        nowMs: Long,
        candidates: List<AudioHousekeepingCandidate>,
        afterId: String? = null,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        retentionMs: Long = DEFAULT_RETENTION_MS,
    ): AudioHousekeepingPlan {
        require(pageSize > 0)
        if (!state.schemaReady || !state.manifestReady || !state.referencesComplete ||
            !state.authenticatedOwner || state.accountGeneration.isBlank() || ownerId.isBlank()
        ) return AudioHousekeepingPlan(emptyList(), null)
        val eligible = candidates.asSequence()
            .filter { it.ownerId == ownerId && it.recordingId.isNotBlank() }
            .filter { afterId == null || it.recordingId > afterId }
            .filter { !it.active && !it.shared && !it.referenced && it.manifestComplete }
            .filter { it.deletedAtMs > 0 && nowMs - it.deletedAtMs >= retentionMs }
            .sortedBy { it.recordingId }
            .take(pageSize)
            .map { it.recordingId }
            .toList()
        return AudioHousekeepingPlan(eligible, eligible.lastOrNull())
    }
}

/**
 * Application-native worker. It returns a plan for a parent-owned authenticated RPC caller;
 * it deliberately has no storage-delete capability. Parent sync must revalidate each id before
 * any future deletion and discard output when accountGeneration changes.
 */
class AudioHousekeepingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Default) {
        val state = AudioHousekeepingState(
            schemaReady = inputData.getBoolean(KEY_SCHEMA_READY, false),
            manifestReady = inputData.getBoolean(KEY_MANIFEST_READY, false),
            referencesComplete = inputData.getBoolean(KEY_REFERENCES_COMPLETE, false),
            authenticatedOwner = inputData.getBoolean(KEY_AUTHENTICATED_OWNER, false),
            accountGeneration = inputData.getString(KEY_ACCOUNT_GENERATION).orEmpty(),
        )
        val ownerId = inputData.getString(KEY_OWNER_ID).orEmpty()
        val encoded = inputData.getString(KEY_CANDIDATES_JSON).orEmpty()
        val now = inputData.getLong(KEY_NOW_MS, 0L)
        if (encoded.isBlank() || now <= 0L || ownerId.isBlank() || state.accountGeneration.isBlank()) return@withContext Result.failure()
        val candidates = runCatching { decodeCandidates(JSONArray(encoded)) }.getOrNull() ?: return@withContext Result.failure()
        val plan = AudioHousekeepingPlanner.page(state, ownerId, now, candidates,
            afterId = inputData.getString(KEY_AFTER_ID),
            pageSize = inputData.getInt(KEY_PAGE_SIZE, AudioHousekeepingPlanner.DEFAULT_PAGE_SIZE),
            retentionMs = inputData.getLong(KEY_RETENTION_MS, AudioHousekeepingPlanner.DEFAULT_RETENTION_MS),
        )
        Result.success(Data.Builder().putStringArray(KEY_PLAN_IDS, plan.recordingIds.toTypedArray()).putString(KEY_NEXT_AFTER_ID, plan.nextAfterId).build())
    }

    companion object {
        const val KEY_SCHEMA_READY = "schema_ready"
        const val KEY_MANIFEST_READY = "manifest_ready"
        const val KEY_REFERENCES_COMPLETE = "references_complete"
        const val KEY_AUTHENTICATED_OWNER = "authenticated_owner"
        const val KEY_ACCOUNT_GENERATION = "account_generation"
        const val KEY_OWNER_ID = "owner_id"
        const val KEY_CANDIDATES_JSON = "candidates_json"
        const val KEY_NOW_MS = "now_ms"
        const val KEY_AFTER_ID = "after_id"
        const val KEY_PAGE_SIZE = "page_size"
        const val KEY_RETENTION_MS = "retention_ms"
        const val KEY_PLAN_IDS = "plan_ids"
        const val KEY_NEXT_AFTER_ID = "next_after_id"

        fun enqueue(context: Context, input: Data): java.util.UUID {
            val request = OneTimeWorkRequestBuilder<AudioHousekeepingWorker>().setInputData(input)
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork("audio-housekeeping", ExistingWorkPolicy.KEEP, request)
            return request.id
        }

        private fun decodeCandidates(array: JSONArray): List<AudioHousekeepingCandidate> = buildList {
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                add(AudioHousekeepingCandidate(o.getString("recordingId"), o.getString("ownerId"), o.getLong("deletedAtMs"),
                    o.optBoolean("active", true), o.optBoolean("shared", true), o.optBoolean("referenced", true), o.optBoolean("manifestComplete", false)))
            }
        }

        fun encodeCandidates(candidates: List<AudioHousekeepingCandidate>): String = JSONArray().apply {
            candidates.forEach { c -> put(JSONObject().apply {
                put("recordingId", c.recordingId); put("ownerId", c.ownerId); put("deletedAtMs", c.deletedAtMs)
                put("active", c.active); put("shared", c.shared); put("referenced", c.referenced); put("manifestComplete", c.manifestComplete)
            }) }
        }.toString()
    }
}
