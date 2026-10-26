package com.hashim.notepad.sync

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicLong

/**
 * Scripted HTTP backend for host sync tests. It deliberately models the v1 protocol rather than
 * accepting the removed table-level upsert: every mutable write is an atomic expected-version CAS,
 * and every mutable GET is returned in server (sync_version,id) order.
 */
internal class VersionedSyncTestServer(
    private val ownerId: String,
) : SyncJsonTransport {
    private val versions = AtomicLong(0)
    private val rows = linkedMapOf<RowKey, JSONObject>()
    private val lock = Any()

    var beforeRequest: ((method: String, path: String, body: String?) -> Unit)? = null
    var afterRequest: ((method: String, path: String, body: String?, response: HttpResponse) -> Unit)? = null
    val requests = mutableListOf<Triple<String, String, String?>>()
    val mutableGetPaths = mutableListOf<String>()

    data class RowKey(val table: String, val id: String)

    fun seed(table: String, row: JSONObject, syncVersion: Long? = null) {
        val copy = JSONObject(row.toString())
        val id = identity(table, copy)
        require(id.isNotBlank()) { "seed row needs an id for $table" }
        val version = syncVersion ?: versions.incrementAndGet()
        versions.updateAndGet { maxOf(it, version) }
        copy.put("user_id", copy.optString("user_id", ownerId))
        copy.put("sync_version", version)
        synchronized(lock) { rows[RowKey(table, id)] = copy }
    }

    fun row(table: String, id: String): JSONObject? = synchronized(lock) {
        rows[RowKey(table, id)]?.let { JSONObject(it.toString()) }
    }

    override fun json(method: String, path: String, token: String?, body: String?, headers: Map<String, String>): HttpResponse {
        beforeRequest?.invoke(method, path, body)
        synchronized(lock) { requests += Triple(method, path, body) }
        val response = when {
            method == "POST" && path == "/rest/v1/rpc/sync_capabilities" -> capabilities()
            method == "POST" && path == SyncConvergence.RPC -> applyRow(body)
            method == "GET" && path.startsWith("/rest/v1/") -> getRows(path)
            method == "DELETE" -> HttpResponse(204, ByteArray(0))
            else -> HttpResponse(200, "[]".toByteArray())
        }
        afterRequest?.invoke(method, path, body, response)
        return response
    }

    private fun capabilities() = jsonResponse(
        JSONArray().put(JSONObject().put("schema_version", SyncConvergence.SCHEMA_VERSION)).toString(),
    )

    /** This is intentionally one synchronized operation: inspect expected version and advance it atomically. */
    private fun applyRow(body: String?): HttpResponse {
        val request = JSONObject(body ?: "{}")
        val table = request.getString("p_table")
        val payload = JSONObject(request.getJSONObject("p_payload").toString())
        if (payload.optString("user_id") != ownerId) {
            return HttpResponse(403, "owner mismatch".toByteArray())
        }
        if (table == "stroke_batches") {
            val parent = synchronized(lock) { rows[RowKey("pages", payload.optString("page_id"))] }
            if (parent == null || parent.optString("user_id") != ownerId) {
                val rejected = JSONObject()
                    .put("applied", false).put("inserted", false).put("conflict", true)
                    .put("current_row", JSONObject().put("id", payload.optString("id")).put("user_id", ownerId).put("sync_version", 0))
                return jsonResponse(JSONArray().put(rejected).toString())
            }
        }
        val expected = request.opt("p_expected_version")
            .takeUnless { it == null || it == JSONObject.NULL }
            ?.let { (it as Number).toLong() }
        val id = identity(table, payload)
        require(id.isNotBlank()) { "sync_apply_row payload needs an id for $table" }
        val key = RowKey(table, id)
        val result = synchronized(lock) {
            val current = rows[key]
            val currentVersion = current?.optLong("sync_version", 0L) ?: 0L
            val canInsert = current == null && expected == null
            val canUpdate = current != null && expected != null && expected == currentVersion
            if (!canInsert && !canUpdate) {
                JSONObject().put("applied", false).put("inserted", false).put("conflict", true)
                    .put("current_row", current ?: JSONObject().put("id", id).put("user_id", ownerId).put("sync_version", currentVersion))
            } else {
                val next = versions.incrementAndGet()
                payload.put("id", id).put("sync_version", next)
                rows[key] = payload
                JSONObject().put("applied", true).put("inserted", canInsert).put("conflict", false)
                    .put("current_row", JSONObject(payload.toString()))
            }
        }
        return jsonResponse(JSONArray().put(result).toString())
    }

    private fun getRows(path: String): HttpResponse {
        val table = path.substringAfter("/rest/v1/").substringBefore('?')
        if (table == "ink_history") return jsonResponse("[]")
        synchronized(lock) {
            mutableGetPaths += path
            require(path.contains("order=sync_version.asc,id.asc")) {
                "mutable GET must use server ordering: $path"
            }
            val query = path.substringAfter('?', "")
            val requestedOwner = Regex("(?:^|&)user_id=eq\\.([^&]+)").find(query)?.groupValues?.get(1)
                ?.let(::decode) ?: ownerId
            val boundary = versionBoundary(query)
            val selected = rows.entries
                .filter { (key, row) ->
                    key.table == table && row.optString("user_id") == requestedOwner &&
                        (boundary == null || after(row, boundary.first, boundary.second))
                }
                .sortedWith(compareBy({ it.value.optLong("sync_version") }, { it.value.optString("id") }))
                .take(limit(query))
                .map { JSONObject(it.value.toString()) }
            return jsonResponse(JSONArray(selected).toString())
        }
    }

    private fun versionBoundary(query: String): Pair<Long, String>? {
        val version = Regex("sync_version\\.gt\\.(\\d+)").find(query)?.groupValues?.get(1)?.toLongOrNull()
            ?: return null
        val id = Regex("sync_version\\.eq\\.$version,id\\.gt\\.([^\\)]+)").find(query)?.groupValues?.get(1)
            ?.let(::decode) ?: ""
        return version to id
    }

    private fun after(row: JSONObject, version: Long, id: String): Boolean {
        val current = row.optLong("sync_version")
        val currentId = row.optString("id")
        return current > version || current == version && currentId > id
    }

    private fun limit(query: String): Int = Regex("(?:^|&)limit=(\\d+)").find(query)?.groupValues?.get(1)?.toIntOrNull() ?: 500

    private fun identity(table: String, row: JSONObject): String = row.optString("id").takeIf { it.isNotBlank() }
        ?: if (table == "ink_timestamps") listOf(
            "ink", row.optString("recording_id"), row.optString("page_id"), row.optString("item_kind"), row.optString("item_key"),
        ).joinToString(":") else ""

    private fun decode(value: String): String = URLDecoder.decode(value, Charsets.UTF_8.name())

    private fun jsonResponse(text: String) = HttpResponse(200, text.toByteArray())
}
