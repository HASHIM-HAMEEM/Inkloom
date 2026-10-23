package com.hashim.notepad.sync

import org.json.JSONObject
import java.net.URLEncoder

/**
 * The pull cursor is deliberately kept as the server's timestamp text rather than an epoch value.
 * PostgREST timestamps can contain fractional seconds beyond millisecond precision.
 */
data class SyncCursor(val updatedAt: String, val id: String? = null)

object SyncCursorCodec {
    const val INITIAL_TIMESTAMP = "1970-01-01T00:00:00Z"

    fun decode(raw: String?): SyncCursor {
        val value = raw?.takeUnless { it.isEmpty() } ?: return SyncCursor(INITIAL_TIMESTAMP)
        if (!value.trimStart().startsWith("{")) return SyncCursor(value)

        val json = JSONObject(value)
        require(json.has("updated_at") && !json.isNull("updated_at")) { "cursor has no updated_at" }
        val id = if (json.has("id") && !json.isNull("id")) json.getString("id") else null
        return SyncCursor(json.getString("updated_at"), id)
    }

    fun encode(cursor: SyncCursor): String = JSONObject()
        .put("updated_at", cursor.updatedAt)
        .put("id", cursor.id ?: JSONObject.NULL)
        .toString()

    /**
     * Returns a PostgREST query fragment. A legacy timestamp-only cursor uses gte so rows tied
     * at that old timestamp are revisited and converted to a composite cursor instead of skipped.
     */
    fun postgrestWhere(cursor: SyncCursor): String {
        val timestamp = queryComponent(cursor.updatedAt)
        return if (cursor.id == null) {
            "updated_at=gte.$timestamp"
        } else {
            "or=(updated_at.gt.$timestamp,and(updated_at.eq.$timestamp,id.gt.${queryComponent(cursor.id)}))"
        }
    }

    private fun queryComponent(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
}
