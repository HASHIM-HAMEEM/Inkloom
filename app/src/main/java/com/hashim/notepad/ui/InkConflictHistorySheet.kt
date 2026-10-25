package com.hashim.notepad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.hashim.notepad.data.InkHistoryCursor
import com.hashim.notepad.data.InkHistoryRevision
import com.hashim.notepad.data.InkHistoryStore
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.ink.StrokeStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Validate the immutable selected payload before the store's transaction can mutate anything.
 * Native Ink decoding is deliberately off the main dispatcher; a malformed history row therefore
 * produces a user-visible error while the current batch and checkpoint remain untouched.
 */
internal suspend fun restoreValidatedInkHistory(
    store: InkHistoryStore,
    pageId: String,
    historyId: String,
): InkHistoryRevision {
    val selected = store.revision(pageId, historyId)
        ?: throw IllegalArgumentException("That recovery version is no longer available.")
    val decoded = try {
        withContext(Dispatchers.Default) { StrokeStore.decode(selected.data) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        throw IllegalArgumentException("This recovery version is corrupted and was not restored.", failure)
    }
    if (decoded.size != selected.strokeCount) {
        throw IllegalArgumentException("This recovery version is incomplete and was not restored.")
    }
    return store.restore(pageId, historyId)
}

/** Local and downloaded encrypted recovery versions; restoring queues the selected layer for sync. */
@Composable
fun InkConflictHistorySheet(
    repo: NotePadRepository,
    pageId: String,
    onDismiss: () -> Unit,
    onRestored: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = remember(repo) { InkHistoryStore(repo) }
    val context = LocalContext.current
    val sync = remember(context) { com.hashim.notepad.sync.SyncManager.get(context) }
    val t = NotePadTheme.tokens
    var revisions by remember(pageId) { mutableStateOf<List<InkHistoryRevision>>(emptyList()) }
    var error by remember(pageId) { mutableStateOf<String?>(null) }
    var restoring by remember(pageId) { mutableStateOf<String?>(null) }
    var cursor by remember(pageId) { mutableStateOf<InkHistoryCursor?>(null) }
    var hasMore by remember(pageId) { mutableStateOf(false) }
    var loading by remember(pageId) { mutableStateOf(false) }
    val listHeight = (LocalConfiguration.current.screenHeightDp * 0.50f).dp

    LaunchedEffect(pageId) {
        loading = true
        error = null
        try {
            val page = store.revisionsPage(pageId, limit = 30, includeData = false)
            revisions = page.revisions
            cursor = page.nextCursor
            hasMore = page.hasMore
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Could not load ink history"
        } finally {
            loading = false
        }
    }
    LaunchedEffect(pageId) {
        if (sync.auth.session.value != null && sync.key() != null) {
            try {
                sync.refreshPageInkRecovery(pageId)
                val page = store.revisionsPage(pageId, 30, includeData = false)
                revisions = page.revisions
                cursor = page.nextCursor
                hasMore = page.hasMore
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = "Cloud recovery unavailable. Local versions remain usable."
            }
        }
    }
    AppSheet(onDismissRequest = onDismiss, title = "Ink recovery") {
        Text(
            "Restore an earlier ink layer. Your current version is kept first. Synced recovery versions are downloaded encrypted.",
            style = MaterialTheme.typography.bodyMedium,
            color = t.ink2,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        error?.let { InlineBanner(it, tone = Tone.Danger) }
        if (loading && revisions.isEmpty()) Text("Loading recovery history…", color = t.ink2)
        if (revisions.isEmpty() && error == null && !loading) Text("No recoverable revisions yet.", color = t.ink2)
        LazyColumn(Modifier.heightIn(max = listHeight), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(revisions, key = { it.id }) { revision ->
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Layer ${revision.layer} · revision ${revision.revision}", style = MaterialTheme.typography.titleSmall, color = t.ink)
                            Text("${revision.strokeCount} strokes · ${DateFormat.getDateTimeInstance().format(Date(revision.capturedAt))}", style = MaterialTheme.typography.bodySmall, color = t.ink2)
                            Text(revision.source, style = MaterialTheme.typography.labelSmall, color = t.ink3)
                        }
                        AppButton("Restore", enabled = restoring == null && !loading, loading = restoring == revision.id, onClick = {
                            restoring = revision.id
                            error = null
                            scope.launch {
                                try {
                                    restoreValidatedInkHistory(store, pageId, revision.id)
                                    onRestored()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    error = failure.message ?: "Could not restore revision"
                                } finally {
                                    restoring = null
                                }
                            }
                        })
                    }
                    AppDivider(Modifier.padding(top = 10.dp))
                }
            }
        }
        if (hasMore) AppTextButton(if (loading) "Loading…" else "Load older revisions", enabled = !loading && restoring == null, modifier = Modifier.fillMaxWidth(), onClick = {
            loading = true
            error = null
            scope.launch {
                try {
                    val page = store.revisionsPage(pageId, 30, cursor, includeData = false)
                    revisions = revisions + page.revisions
                    cursor = page.nextCursor
                    hasMore = page.hasMore
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message ?: "Could not load older history"
                } finally {
                    loading = false
                }
            }
        })
    }
}
