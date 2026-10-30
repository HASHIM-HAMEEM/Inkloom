package com.hashim.notepad.ui

import com.hashim.notepad.audio.AudioStorageCleanupResult
import com.hashim.notepad.sync.SyncState
import com.hashim.notepad.sync.SyncStatus

/**
 * User-facing account wording derived only from the real sync state. Keeping these decisions
 * outside the composable prevents a successful timestamp from masking retained conflicts.
 */
internal fun accountSyncHeadline(
    state: SyncState,
    passphraseOnServer: Boolean?,
    conflictCount: Int,
    pending: Int,
): String = when (state) {
    SyncState.DISABLED -> "Sync is not configured in this build"
    SyncState.SIGNED_OUT -> "Your notes stay on this device"
    SyncState.NEEDS_KEY -> when (passphraseOnServer) {
        true -> "Enter the passphrase you chose on your other device"
        false -> "Choose an encryption passphrase to start syncing"
        null -> "Checking your account…"
    }
    SyncState.IDLE -> when {
        conflictCount > 0 -> "Review retained conflicts"
        pending > 0 -> "Ready to sync"
        else -> "Connected"
    }
    SyncState.SYNCING -> "Syncing your notes…"
    SyncState.ERROR -> "Sync stopped"
    SyncState.OFFLINE -> "Offline — changes are queued"
}

/** Gives the phone action row a truthful next step instead of a generic cloud check message. */
internal fun accountSyncActionSubtitle(status: SyncStatus): String = when (status.state) {
    SyncState.ERROR -> pendingSyncDetail(status, "Retry sync")
    SyncState.OFFLINE -> pendingSyncDetail(status, "Retry when you're back online")
    SyncState.SYNCING -> "Sync in progress"
    else -> if (status.pending > 0) pendingSyncDetail(status, "") else "Check for changes from other devices"
}

private fun pendingSyncDetail(status: SyncStatus, prefix: String): String {
    val waiting = if (status.pending == 1) "1 change waiting" else "${status.pending} changes waiting"
    return if (prefix.isBlank()) waiting else "$prefix · $waiting"
}

internal data class AudioCleanupOutcome(val complete: Boolean, val text: String)

/** A partial cleanup is an error outcome, never a green success message. */
internal fun audioCleanupOutcomeMessage(result: AudioStorageCleanupResult): AudioCleanupOutcome {
    val removed = "Removed ${result.removedObjects} old cloud audio segment${if (result.removedObjects == 1) "" else "s"}."
    val detail = result.message?.takeIf { it.isNotBlank() }
    return if (result.complete) {
        AudioCleanupOutcome(true, "$removed Local files kept." + (detail?.let { " $it" } ?: ""))
    } else {
        AudioCleanupOutcome(
            false,
            "Cloud cleanup incomplete. $removed Local files kept. ${detail ?: "Run cleanup again when the account is ready."}",
        )
    }
}
