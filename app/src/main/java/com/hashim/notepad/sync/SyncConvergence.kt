package com.hashim.notepad.sync

import org.json.JSONArray
import org.json.JSONObject

/** A server-issued ordering/version token. It is never derived from a client clock. */
data class SyncServerCursor(val version: Long, val id: String)

data class SyncApplyResult(
    val applied: Boolean,
    val inserted: Boolean,
    val conflict: Boolean,
    val row: JSONObject?,
) {
    val serverVersion: Long? get() = row?.optLong("sync_version")?.takeIf { it > 0L }
}

/** The server must not fall back to the old unconditional upsert protocol. */
class SyncCompatibilityException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

internal object SyncConvergence {
	const val RPC = "/rest/v1/rpc/sync_apply_row"
	/** v1 tables are deliberately quarantined; v2 carries the captured account owner. */
	const val LOCAL_VERSIONS = "sync_versions_v2"
	const val LOCAL_CONFLICTS = "sync_conflicts_v2"
	const val CONFLICT_ARCHIVE = "sync_conflict_candidates_v2"
	const val SCHEMA_VERSION = "sync_convergence.v1"

	data class Conflict(
		val tableName: String,
		val rowId: String,
		val remoteVersion: Long,
		val localFingerprint: String,
		val originalDevice: String,
	)

	data class ResolutionResult(val resolved: Boolean, val message: String? = null)

	class ResolutionException(message: String) : IllegalStateException(message)

    fun body(table: String, row: JSONObject, expectedVersion: Long?): String = JSONObject()
        .put("p_table", table)
        .put("p_payload", row)
        .put("p_expected_version", expectedVersion ?: JSONObject.NULL)
        .toString()

    fun parse(response: String): SyncApplyResult {
        val rows = JSONArray(response)
        require(rows.length() == 1) { "sync_apply_row returned ${rows.length()} rows" }
        val item = rows.getJSONObject(0)
        val row = item.opt("current_row").takeUnless { it == null || it == JSONObject.NULL }?.let { JSONObject(it.toString()) }
        val applied = item.optBoolean("applied", false)
        val conflict = item.optBoolean("conflict", false)
        // An applied response is the only point at which push() may later clear the
        // outbox. Require the server's committed row and ordering token here; otherwise
        // a truncated/misconfigured RPC response could be treated as a successful write
        // and permanently discard a local pending mutation.
        if (applied && (row == null || row.optLong("sync_version", 0L) <= 0L)) {
            throw SyncCompatibilityException("sync_apply_row returned an applied row without a server sync_version")
        }
        // A conflict is only actionable when the server supplies a retained candidate. A
        // null/zero-version row can represent an ownership or UUID denial, but it is not a
        // trustworthy candidate: reject it before the caller can record a bogus conflict or
        // accidentally treat the queued local mutation as handled.
        if (conflict && (row == null || row.optLong("sync_version", 0L) <= 0L)) {
            throw SyncCompatibilityException("sync_apply_row returned a conflict without a retained server row and sync_version")
        }
        if (applied && conflict) throw SyncCompatibilityException("sync_apply_row returned both applied and conflict")
        if (!applied && !conflict) throw SyncCompatibilityException("sync_apply_row returned neither applied nor conflict")
        return SyncApplyResult(
            applied = applied,
            inserted = item.optBoolean("inserted", false),
            conflict = conflict,
            row = row,
        )
    }

    fun looksLikeMissingSchema(error: HttpException): Boolean =
        error.code == 404 || error.code == 400 && error.message.orEmpty().lowercase().let {
            "sync_apply_row" in it || "sync_version" in it || "function" in it && "does not exist" in it
        }
}
