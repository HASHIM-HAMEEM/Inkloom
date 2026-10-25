package com.hashim.notepad.audio

/**
 * Process-local owner for the single foreground recording service.
 *
 * Every service command is still dispatched on the service main looper, but this small synchronized
 * state holder makes the ownership rule explicit and testable. Release is conditional so a late
 * cleanup from an older session cannot clear a newer owner.
 */
internal class AudioSessionOwner {
    data class Session(val recordingId: String, val notebookId: String)

    enum class StartResult {
        CLAIMED,
        ALREADY_OWNED,
        REJECTED,
    }

    @Volatile
    private var owner: Session? = null

    @Synchronized
    fun tryClaim(recordingId: String, notebookId: String): StartResult {
        val current = owner
        return when {
            current == null -> {
                owner = Session(recordingId, notebookId)
                StartResult.CLAIMED
            }
            current.recordingId == recordingId && current.notebookId == notebookId ->
                StartResult.ALREADY_OWNED
            else -> StartResult.REJECTED
        }
    }

    /** Returns true only when this session actually released the current owner. */
    @Synchronized
    fun release(recordingId: String): Boolean {
        if (owner?.recordingId != recordingId) return false
        owner = null
        return true
    }

    fun current(): Session? = owner
}
