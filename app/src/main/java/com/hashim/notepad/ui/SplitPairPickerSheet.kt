package com.hashim.notepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.ui.icons.AppIcons

@Composable
fun SplitPairPickerSheet(
    repo: NotePadRepository,
    primaryNotebookId: String,
    onDismiss: () -> Unit,
    onSelectNotebook: (String) -> Unit,
    onNewLectureNotes: () -> Unit,
) {
    val t = NotePadTheme.tokens
    val forwardIcon = if (LocalLayoutDirection.current == LayoutDirection.Rtl) AppIcons.ChevronLeft else AppIcons.ChevronRight
    val notebooks by remember(repo) { repo.notebooks() }.collectAsState(initial = emptyList())
    val primary = notebooks.firstOrNull { it.id == primaryNotebookId }
    val recent = remember(notebooks, primaryNotebookId) {
        notebooks.asSequence()
            .filter { it.id != primaryNotebookId }
            .sortedWith(
                compareByDescending<com.hashim.notepad.data.Notebook> { it.folderId == primary?.folderId }
                    .thenByDescending { it.lastOpenedAt ?: it.updatedAt },
            )
            .toList()
    }

    AppSheet(
        onDismissRequest = onDismiss,
        title = "Open side by side",
        subtitle = "Pair a document with ${primary?.title.orEmpty()}",
        scrollable = false,
    ) {
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "create") {
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.card))
                        .background(t.accentSoft)
                        .clickable(onClick = onNewLectureNotes)
                        .heightIn(min = 64.dp)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(t.accent), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.Icon(AppIcons.FilePlus, "New lecture notes", tint = t.onAccent, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("New lecture notes", style = MaterialTheme.typography.titleMedium, color = t.ink)
                        Text("Create notes in the same subject", style = MaterialTheme.typography.bodySmall, color = t.ink2)
                    }
                    androidx.compose.material3.Icon(forwardIcon, "Choose a document", tint = t.accentInk, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.height(8.dp))
            }
            if (recent.isNotEmpty()) item(key = "heading") { SheetSection("Recent documents", modifier = Modifier.padding(horizontal = 8.dp)) }
            items(recent, key = { "notebook:${it.id}" }) { notebook ->
                val coverData by remember(repo, notebook.id) { repo.notebookCover(notebook.id) }
                    .collectAsState(initial = com.hashim.notepad.data.NotebookCover(null, false))
                val selected = notebook.id == primaryNotebookId
                val canPair = notebook.pageCount > 0
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.card))
                        .alpha(if (canPair) 1f else 0.62f)
                        .background(if (selected) t.accentSoft else t.surface2)
                        .clickable(enabled = canPair, onClick = { onSelectNotebook(notebook.id) })
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverFrame(Modifier.size(width = 54.dp, height = 70.dp), elevation = 0.dp) {
                        PagePreview(
                            repo = repo,
                            page = coverData.page,
                            paperColor = t.page,
                            renderEnabled = true,
                            renderScale = 0.35f,
                            modifier = Modifier.fillMaxWidth().height(70.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(notebook.title, style = MaterialTheme.typography.titleMedium, color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (canPair) "${notebook.pageCount} pages · ${notebook.language}" else "No pages yet · add a page first",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (canPair) t.ink3 else t.warning,
                        )
                    }
                    if (selected && canPair) {
                        Box(Modifier.size(28.dp).clip(RoundedCornerShape(10.dp)).background(t.accent), contentAlignment = Alignment.Center) {
                            androidx.compose.material3.Icon(AppIcons.Check, "Selected", tint = t.onAccent, modifier = Modifier.size(17.dp))
                        }
                    } else if (canPair) {
                        androidx.compose.material3.Icon(forwardIcon, "Pair this document", tint = t.ink3, modifier = Modifier.size(20.dp))
                    } else {
                        androidx.compose.material3.Icon(AppIcons.Lock, "Unavailable: notebook has no pages", tint = t.warning, modifier = Modifier.size(20.dp))
                    }
                }
            }
            if (recent.isEmpty()) item(key = "empty") {
                EmptyState(AppIcons.Library, "No other documents yet", "Create another notebook to open it beside this one.", modifier = Modifier.padding(vertical = 24.dp))
            }
        }
    }
}
