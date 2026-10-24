package com.hashim.notepad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.hashim.notepad.data.Folder
import com.hashim.notepad.data.NotePadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Confirmation copy is kept pure so count-specific policy can be tested without Compose. */
internal fun subjectDeleteConfirmationCopy(notebookCount: Int): String {
    val count = notebookCount.coerceAtLeast(0)
    return when (count) {
        0 -> "This subject is empty. Deleting it removes only the subject; nothing else is deleted."
        1 -> "This deletes only the subject. Its 1 notebook and all of its pages, assets, and recordings will be preserved in All (No subject)."
        else -> "This deletes only the subject. Its $count notebooks and all of their pages, assets, and recordings will be preserved in All (No subject)."
    }
}

/** Reusable actions for a subject. The actions are stacked to remain usable in narrow dialogs. */
@Composable
internal fun SubjectActionsDialog(
    folder: Folder,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = NotePadTheme.tokens
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(folder.name) },
        text = { Text("Subject actions") },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppTextButton("Rename", onClick = onRename, modifier = Modifier.fillMaxWidth())
                AppTextButton("Delete", onClick = onDelete, modifier = Modifier.fillMaxWidth(), color = t.danger)
                AppTextButton("Cancel", onClick = onDismiss, modifier = Modifier.fillMaxWidth(), color = t.ink2)
            }
        },
    )
}

/**
 * Confirms deleting only a subject. Repository deletion unassigns its notebooks and tombstones
 * the subject; it does not delete notebooks, pages, assets, or recordings.
 */
@Composable
internal fun SubjectDeleteDialog(
    repo: NotePadRepository,
    folder: Folder,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit,
) {
    val countFlow = remember(repo, folder.id) { repo.notebooks().map { notebooks -> notebooks.count { it.folderId == folder.id } } }
    val notebookCount by countFlow.collectAsState(initial = -1)
    val scope = rememberCoroutineScope()
    var busy by remember(folder.id) { mutableStateOf(false) }
    var commitStarted by remember(folder.id) { mutableStateOf(false) }
    var failure by remember(folder.id) { mutableStateOf<String?>(null) }
    val t = NotePadTheme.tokens

    AppAlertDialog(
        onDismissRequest = if (busy) ({}) else onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = !busy,
            dismissOnClickOutside = !busy,
        ),
        title = { Text("Delete “${folder.name}”?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (notebookCount < 0) "Checking subject contents…" else subjectDeleteConfirmationCopy(notebookCount))
                failure?.let { message ->
                    Text(
                        text = "Could not delete this subject. $message",
                        color = t.danger,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        },
        confirmButton = {
            AppTextButton(
                text = if (busy) "Deleting…" else "Delete",
                enabled = notebookCount >= 0 && !busy && !commitStarted,
                onClick = {
                    if (notebookCount < 0 || busy || commitStarted) return@AppTextButton
                    commitStarted = true
                    busy = true
                    failure = null
                    scope.launch {
                        try {
                            repo.deleteFolder(folder.id)
                            busy = false
                            onDeleted()
                        } catch (error: Throwable) {
                            if (error is CancellationException) throw error
                            busy = false
                            commitStarted = false
                            failure = error.message?.takeIf { it.isNotBlank() }
                                ?: "Please try again."
                        }
                    }
                },
                color = t.danger,
            )
        },
        dismissButton = {
            AppTextButton("Cancel", onClick = onDismiss, enabled = !busy, color = t.ink2)
        },
    )
}
