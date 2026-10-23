package com.hashim.notepad.audio

import com.hashim.notepad.sync.HttpResponse
import com.hashim.notepad.sync.SupabaseHttp
import com.hashim.notepad.sync.SupabaseHttp.orThrow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Cloud-only removal; local files remain available for backup. No admin credentials or SQL deletes. */
data class AudioStorageCleanupResult(val removedObjects: Int, val skippedRecordings: Int, val complete: Boolean, val message: String? = null)

class AudioStorageCleaner(
    private val request: (String, String, String, String?) -> HttpResponse = { method, path, token, body ->
        SupabaseHttp.json(method, path, token, body)
    },
) {
    fun clean(uid: String, token: () -> String, ownerStillCurrent: () -> Boolean, maxRecordings: Int = 50): AudioStorageCleanupResult {
        if (runCatching { UUID.fromString(uid) }.isFailure || !ownerStillCurrent()) {
            return AudioStorageCleanupResult(0, 0, false, "Sign in to the current owner account first")
        }
        var removed = 0
        var skipped = 0
        return try {
            val limit = maxRecordings.coerceIn(1, 50)
            val candidates = JSONArray(call("POST", "/rest/v1/rpc/audio_housekeeping_page", token, ownerStillCurrent,
                JSONObject().put("p_after_id", JSONObject.NULL).put("p_limit", limit).put("p_retention", "7 days").toString()).text)
            for (i in 0 until candidates.length()) {
                val recordingId = candidates.getJSONObject(i).getString("recording_id")
                require(runCatching { UUID.fromString(recordingId) }.isSuccess) { "Invalid cleanup candidate" }
                val lease = UUID.randomUUID().toString()
                val claimBody = JSONObject().put("p_recording_id", recordingId).put("p_lease_id", lease).put("p_lease_seconds", 300).toString()
                val claimed = call("POST", "/rest/v1/rpc/audio_housekeeping_claim", token, ownerStillCurrent, claimBody).text.trim() == "true"
                if (!claimed) { skipped++; continue }
                try {
                    val refs = JSONArray(call("POST", "/rest/v1/rpc/audio_housekeeping_objects", token, ownerStillCurrent,
                        JSONObject().put("p_recording_id", recordingId).put("p_limit", 1000).toString()).text)
                    val names = buildList {
                        for (j in 0 until refs.length()) {
                            val name = refs.getJSONObject(j).getString("object_id")
                            require(isOwnedAudioObject(uid, name)) { "Cleanup refused an invalid or foreign object name" }
                            add(name)
                        }
                    }.distinct()
                    if (names.isEmpty()) { skipped++; continue }
                    var recordingSkipped = false
                    for (chunk in names.chunked(100)) {
                        // The restrictive RLS guard AND BEFORE DELETE trigger revalidate references,
                        // grace, ownership and lease at the actual storage operation, not only here.
                        val response = call("DELETE", "/storage/v1/object/assets", token, ownerStillCurrent,
                            JSONObject().put("prefixes", JSONArray(chunk)).toString())
                        val actual = JSONArray(response.text)
                        val returnedNames = buildSet {
                            for (j in 0 until actual.length()) add(actual.getJSONObject(j).getString("name"))
                        }
                        require(returnedNames.all { it in chunk }) { "Unexpected storage deletion response" }
                        removed += returnedNames.size
                        if (returnedNames.size != chunk.size) recordingSkipped = true
                    }
                    if (recordingSkipped || refs.length() == 1000) skipped++
                } finally {
                    if (ownerStillCurrent()) runCatching {
                        call("POST", "/rest/v1/rpc/audio_housekeeping_release", token, ownerStillCurrent,
                            JSONObject().put("p_recording_id", recordingId).put("p_lease_id", lease).toString())
                    }
                }
            }
            AudioStorageCleanupResult(removed, skipped, candidates.length() < limit && skipped == 0,
                if (skipped > 0 || candidates.length() == limit) "Some objects were protected or deferred; run cleanup again after sync" else null)
        } catch (error: Exception) {
            AudioStorageCleanupResult(removed, skipped, false, error.message?.take(240) ?: "Cleanup stopped safely")
        }
    }

    private fun call(method: String, path: String, token: () -> String, current: () -> Boolean, body: String? = null): HttpResponse {
        check(current()) { "Account changed; cleanup cancelled" }
        val credential = token()
        check(current()) { "Account changed; cleanup cancelled" }
        return request(method, path, credential, body).orThrow()
    }

    companion object {
        fun isOwnedAudioObject(uid: String, name: String): Boolean =
            name.startsWith("$uid/") && name.split('/').none { it.isBlank() || it == "." || it == ".." } && '\\' !in name && '\u0000' !in name
    }
}
