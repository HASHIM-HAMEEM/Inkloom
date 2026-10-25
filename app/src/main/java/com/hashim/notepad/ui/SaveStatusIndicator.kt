package com.hashim.notepad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hashim.notepad.data.SavePhase
import com.hashim.notepad.data.SaveState
import com.hashim.notepad.sync.SyncDelivery
import com.hashim.notepad.sync.SyncState
import com.hashim.notepad.sync.SyncStatus
import com.hashim.notepad.ui.icons.AppIcons

fun saveStatusLabel(phase: SavePhase, pending: Boolean = false): String = when (phase) {
    SavePhase.CLEAN -> "Not edited"
    SavePhase.DIRTY -> "Save pending"
    SavePhase.SAVING -> "Saving…"
    SavePhase.SAVED -> "Saved"
    SavePhase.FAILED -> if (pending) "Save failed · Retry" else "Save failed"
}

/** Honest sync wording used after local-save state has been given priority. */
fun syncStatusLabel(status: SyncStatus, localCompletedAt: Long? = null): String = when (status.state) {
    SyncState.DISABLED -> "Sync disabled"
    SyncState.SIGNED_OUT -> "Signed out"
    SyncState.NEEDS_KEY -> "Sync needs key"
    SyncState.SYNCING -> "Syncing"
    SyncState.OFFLINE -> "Offline"
    SyncState.ERROR -> "Sync failed"
    SyncState.IDLE -> when {
        // A cached pending count can briefly be zero after a local write. Only a real IDLE
        // confirmation newer than the local durable completion may claim cloud delivery.
        status.delivery == SyncDelivery.UP_TO_DATE &&
            status.lastSyncAt > 0L &&
            localCompletedAt != null && status.lastSyncAt >= localCompletedAt -> "Synced"
        status.delivery == SyncDelivery.OFFLINE -> "Offline"
        status.delivery == SyncDelivery.FAILED -> "Sync failed"
        else -> "Pending sync"
    }
}

/**
 * Combines local durability and cloud delivery without ever implying that a pending/offline/error
 * snapshot is synced. Local save phases always win over sync wording.
 */
fun combinedSaveStatusLabel(state: SaveState, syncStatus: SyncStatus? = null): String {
    val local = if (state.phase == SavePhase.SAVED) "Saved on device" else saveStatusLabel(state.phase, state.pending)
    if (syncStatus == null) return local
    val sync = if (
        state.phase == SavePhase.DIRTY || state.phase == SavePhase.SAVING
    ) {
        // The server's last successful timestamp can predate this still-uncommitted local edit.
        when (syncStatus.state) {
            SyncState.SYNCING -> "Syncing"
            SyncState.OFFLINE -> "Offline"
            SyncState.ERROR -> "Sync failed"
            SyncState.DISABLED -> "Sync disabled"
            SyncState.SIGNED_OUT -> "Signed out"
            SyncState.NEEDS_KEY -> "Sync needs key"
            SyncState.IDLE -> "Pending sync"
        }
    } else {
        syncStatusLabel(syncStatus, state.completedAt)
    }
    val delivery = when {
        state.phase == SavePhase.FAILED -> null
        else -> sync
    }
    return if (delivery.isNullOrBlank()) local else "$local · $delivery"
}

/** Full semantic text retains the durable-write error even when the visible phone label ellipsizes. */
fun saveStatusSemanticLabel(
    state: SaveState,
    syncStatus: SyncStatus? = null,
    pageLabel: String? = null,
): String {
    val base = combinedSaveStatusLabel(state, syncStatus)
    val error = state.errorMessage?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
    return listOfNotNull(pageLabel?.takeIf { it.isNotBlank() }, "$base$error").joinToString(" · ")
}

/** Phone text prioritizes current save state; full detail stays in the semantic label. */
fun compactSaveStatusLabel(state: SaveState, syncStatus: SyncStatus? = null, pageLabel: String? = null): String {
    val short = when (state.phase) {
        SavePhase.CLEAN -> "Ready"
        SavePhase.DIRTY -> "Pending"
        SavePhase.SAVING -> "Saving…"
        SavePhase.FAILED -> if (state.pending) "Retry save" else "Save failed"
        SavePhase.SAVED -> when (syncStatus?.let { syncStatusLabel(it, state.completedAt) }) {
            "Synced" -> "Synced"
            "Offline" -> "Offline"
            "Sync failed" -> "Sync error"
            "Syncing" -> "Syncing"
            else -> "Saved"
        }
    }
    if (state.pending || state.phase == SavePhase.FAILED) return short
    val page = pageLabel?.let { Regex("^Page (\\d+) of (\\d+)$").matchEntire(it) }
    return if (page == null) short else "$short · ${page.groupValues[1]}/${page.groupValues[2]}"
}

/**
 * Compact, parent-integrable indicator. It never displays Saved for DIRTY/SAVING; Failed exposes
 * an explicit local-save retry action supplied by the editor coordinator. Sync status is read-only:
 * this component never starts authentication or transport work.
 */
@Composable
fun SaveStatusIndicator(
    state: SaveState,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    syncStatus: SyncStatus? = null,
    pageLabel: String? = null,
    compact: Boolean = false,
) {
    val t = NotePadTheme.tokens
    val syncHasIssue = syncStatus?.delivery == SyncDelivery.OFFLINE || syncStatus?.delivery == SyncDelivery.FAILED
    val (bg, fg) = when {
        state.phase == SavePhase.FAILED -> t.dangerSoft to t.danger
        syncHasIssue -> t.warningSoft to t.warning
        state.phase == SavePhase.SAVED -> t.successSoft to t.success
        state.phase == SavePhase.SAVING || state.phase == SavePhase.DIRTY -> t.accentSoft to t.accentInk
        else -> t.surface2 to t.ink2
    }
    val semanticLabel = saveStatusSemanticLabel(state, syncStatus, pageLabel)
    val visibleLabel = if (compact) compactSaveStatusLabel(state, syncStatus, pageLabel) else listOfNotNull(
        pageLabel?.takeIf { it.isNotBlank() },
        combinedSaveStatusLabel(state, syncStatus),
    ).joinToString(" · ")
    val retryEnabled = state.phase == SavePhase.FAILED && onRetry != null
    Surface(
        onClick = if (retryEnabled) onRetry!! else ({}),
        enabled = retryEnabled,
        modifier = modifier.semantics { contentDescription = semanticLabel },
        shape = RoundedCornerShape(50),
        color = if (compact) Color.Transparent else bg,
        contentColor = fg,
    ) {
        Row(
            Modifier
                .then(if (compact) Modifier.fillMaxWidth() else Modifier)
                .padding(horizontal = if (compact) 6.dp else 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            when (state.phase) {
                SavePhase.SAVING -> CircularProgressIndicator(color = fg, strokeWidth = 1.8.dp, modifier = Modifier.size(13.dp))
                SavePhase.DIRTY -> Icon(AppIcons.Save, null, tint = fg, modifier = Modifier.size(14.dp))
                SavePhase.SAVED -> Icon(AppIcons.Check, null, tint = fg, modifier = Modifier.size(14.dp))
                SavePhase.FAILED -> Icon(AppIcons.CircleAlert, null, tint = fg, modifier = Modifier.size(14.dp))
                SavePhase.CLEAN -> Unit
            }
            Text(
                visibleLabel,
                color = fg,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall.copy(fontSize = if (compact) 11.sp else 12.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
