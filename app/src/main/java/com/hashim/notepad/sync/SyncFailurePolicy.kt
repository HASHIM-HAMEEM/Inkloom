package com.hashim.notepad.sync

internal object SyncFailurePolicy {
    fun shouldRetryHttp(code: Int): Boolean = code == 408 || code == 429 || code in 500..599
    fun shouldClearSession(code: Int): Boolean = code == 400 || code == 401

    /**
     * 403 is an ownership/RLS refusal. A 409 is retained only when the backend
     * identifies the known global-UUID/duplicate identity conflict; unrelated
     * conflicts still surface to the caller for an explicit recovery decision.
     */
    fun isOwnershipConflict(code: Int, message: String): Boolean {
        if (code == 403) return true
        if (code != 409) return false
        val value = message.lowercase()
        return "global_uuid" in value || "global uuid" in value ||
            ("duplicate key" in value && "id" in value)
    }
}
