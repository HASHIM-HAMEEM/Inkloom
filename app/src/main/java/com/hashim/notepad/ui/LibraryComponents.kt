package com.hashim.notepad.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hashim.notepad.data.Folder
import com.hashim.notepad.data.Notebook
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.ui.icons.AppIcons
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * Library building blocks (Folio).
 *
 * A notebook is shown as what it is: a sheet of paper. The first page is the cover, drawn on the
 * library's neutral preview paper, with the subject retained in the metadata below.
 * Titles sit under the sheet, like file names under documents in Samsung Notes / HyperOS Notes.
 */

/** Slightly wider document card: enough preview area without making the library feel airy. */
private const val TILE_ASPECT = 1.16f

/** Human date for library metadata: "Just now", "12 min ago", "Today, 14:05", "Yesterday", "Mon", "Oct 3". */
internal fun friendlyDate(timeMs: Long, nowMs: Long = System.currentTimeMillis(), locale: Locale = Locale.getDefault()): String {
    val elapsed = (nowMs - timeMs).coerceAtLeast(0L)
    val minutes = elapsed / 60_000L
    if (minutes < 1) return "Just now"
    if (minutes < 60) return "$minutes min ago"
    val then = Calendar.getInstance().apply { timeInMillis = timeMs }
    val now = Calendar.getInstance().apply { timeInMillis = nowMs }
    val dayDiff = daysBetween(then, now)
    return when {
        dayDiff == 0 -> "Today, " + SimpleDateFormat("HH:mm", locale).format(Date(timeMs))
        dayDiff == 1 -> "Yesterday"
        dayDiff in 2..6 -> SimpleDateFormat("EEE", locale).format(Date(timeMs))
        then.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> SimpleDateFormat("MMM d", locale).format(Date(timeMs))
        else -> SimpleDateFormat("MMM d, yyyy", locale).format(Date(timeMs))
    }
}

private fun daysBetween(from: Calendar, to: Calendar): Int {
    fun dayStart(c: Calendar) = (c.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    return ((dayStart(to) - dayStart(from)) / 86_400_000L).toInt()
}

internal fun pageCountLabel(count: Int) = "$count page${if (count == 1) "" else "s"}"

internal fun parseHexColor(hex: String?): Color? =
    hex?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }

/** Grid tile: neutral paper sheet, title, document type and quiet metadata underneath. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NotebookTile(
    repo: NotePadRepository,
    notebook: Notebook,
    subject: Folder?,
    renderThumbnail: Boolean,
    onOpen: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    longPressForActions: Boolean = true,
) {
    val t = NotePadTheme.tokens
    val pages by repo.pages(notebook.id).collectAsState(emptyList())
    val isPdf = pages.any { it.kind == PageKind.PDF }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) Motion.pressScale else 1f, tween(Motion.press, easing = Motion.emphasized), label = "tile-press")
    val shape = RoundedCornerShape(Radius.md)
    val paper = libraryPreviewPaper()
    Column(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(Radius.md))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClickLabel = "Open ${notebook.title}",
                onClick = onOpen,
                onLongClickLabel = if (longPressForActions) "Notebook actions" else null,
                onLongClick = onMore.takeIf { longPressForActions },
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(TILE_ASPECT)
                .clip(shape)
                .background(paper)
                .border(Spec.hairline, t.border, shape)
                .then(coverModifier),
        ) {
            when {
                notebook.documentKind == "file" -> FileCover(notebook, Modifier.fillMaxSize())
                pages.isNotEmpty() -> PagePreview(repo, pages.first(), paper, Modifier.fillMaxSize(), renderEnabled = renderThumbnail)
                else -> BookCover(notebook.title, paper, false, Modifier.fillMaxSize())
            }
            notebookDocumentLabel(notebook, isPdf)?.let { label ->
                KindBadge(label, Modifier.align(Alignment.TopEnd).padding(8.dp))
            }
            if (notebook.lastOpenedAt != null && notebook.pageCount > 1) {
                ReadingProgress(
                    ((notebook.lastPageIndex + 1f) / notebook.pageCount).coerceIn(0f, 1f),
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 2.dp)) {
                Text(
                    notebook.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    buildString {
                        notebookDocumentLabel(notebook, isPdf)?.let { append(it).append(" · ") }
                        append(pageCountLabel(notebook.pageCount)).append(" · ").append(friendlyDate(notebook.updatedAt))
                    },
                    style = MaterialTheme.typography.bodySmall, color = t.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            AppIconButton(AppIcons.MoreVertical, "More for ${notebook.title}", onClick = onMore, size = 40.dp, glyphSize = 18.dp, tint = t.ink3)
        }
    }
}

/** List row: small sheet thumbnail, title, subject + metadata, overflow. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NotebookListRow(
    repo: NotePadRepository,
    notebook: Notebook,
    subject: Folder?,
    renderThumbnail: Boolean,
    onOpen: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    coverModifier: Modifier = Modifier,
    longPressForActions: Boolean = true,
) {
    val t = NotePadTheme.tokens
    val pages by repo.pages(notebook.id).collectAsState(emptyList())
    val isPdf = pages.any { it.kind == PageKind.PDF }
    val interaction = remember { MutableInteractionSource() }
    val thumbShape = RoundedCornerShape(Radius.xs)
    val paper = libraryPreviewPaper()
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.md))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onOpen,
                onLongClickLabel = if (longPressForActions) "Notebook actions" else null,
                onLongClick = onMore.takeIf { longPressForActions },
            )
            .pressable(interaction)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 42.dp, height = 56.dp)
                .clip(thumbShape)
                .background(paper)
                .border(Spec.hairline, t.border, thumbShape)
                .then(coverModifier),
        ) {
            when {
                notebook.documentKind == "file" -> FileCover(notebook, Modifier.fillMaxSize())
                pages.isNotEmpty() -> PagePreview(repo, pages.first(), paper, Modifier.fillMaxSize(), renderEnabled = renderThumbnail)
                else -> BookCover(notebook.title, paper, false, Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                notebook.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (subject != null) {
                    Text(subject.name, style = MaterialTheme.typography.bodySmall, color = t.ink2, maxLines = 1)
                    Text("  ·  ", style = MaterialTheme.typography.bodySmall, color = t.ink3)
                }
                Text(
                    buildString {
                        notebookDocumentLabel(notebook, isPdf)?.let { append(it).append(" · ") }
                        append(pageCountLabel(notebook.pageCount)).append(" · ").append(friendlyDate(notebook.updatedAt))
                    },
                    style = MaterialTheme.typography.bodySmall, color = t.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (notebook.lastOpenedAt != null && notebook.pageCount > 1) {
            Spacer(Modifier.width(12.dp))
            ReadingProgress(((notebook.lastPageIndex + 1f) / notebook.pageCount).coerceIn(0f, 1f), Modifier.width(48.dp))
        }
        AppIconButton(AppIcons.MoreVertical, "More for ${notebook.title}", onClick = onMore, size = 40.dp, glyphSize = 18.dp, tint = t.ink3)
    }
}

/** Section title with count on the left; sort menu trigger and list/grid switch on the right. */
@Composable
internal fun LibrarySectionBar(
    title: String,
    count: Int,
    sortLabel: String,
    onSortClick: () -> Unit,
    gridView: Boolean,
    onViewChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    sortMenu: @Composable () -> Unit = {},
) {
    val t = NotePadTheme.tokens
    Row(modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = t.ink, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.width(8.dp))
        Box(Modifier.clip(CircleShape).background(t.surface2).padding(horizontal = 8.dp, vertical = 2.dp)) {
            Text("$count", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = t.ink2)
        }
        Spacer(Modifier.weight(1f))
        Box {
            Row(
                Modifier.clip(CircleShape).combinedClickableCompat(onSortClick).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Sort, null, tint = t.ink2, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(sortLabel, style = MaterialTheme.typography.labelLarge, color = t.ink2)
            }
            sortMenu()
        }
        Spacer(Modifier.width(4.dp))
        AppSegmented(
            options = listOf("List", "Grid"),
            selectedIndex = if (gridView) 1 else 0,
            onSelect = { onViewChange(it == 1) },
            icons = listOf(AppIcons.List, AppIcons.Grid),
            iconOnly = true,
            height = 36.dp,
            modifier = Modifier.width(84.dp),
        )
    }
}

/** Tablet/desktop header: compact sans title and count on the left, actions on the same line. */
@Composable
internal fun LibraryWideHeader(
    title: String,
    subtitle: String,
    horizontalPadding: Dp,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
) {
    val t = NotePadTheme.tokens
    Row(
        modifier.fillMaxWidth().padding(start = horizontalPadding, end = horizontalPadding, top = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = t.ink2, maxLines = 1)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

@Composable
private fun KindBadge(text: String, modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(t.ink.copy(alpha = 0.82f)).padding(horizontal = 6.dp, vertical = 3.dp)) {
        Text(text, color = t.bg, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp))
    }
}

/** A truthful, compact indicator for imported documents; ordinary notebooks stay uncluttered. */
private fun notebookDocumentLabel(notebook: Notebook, isPdf: Boolean): String? = when {
    notebook.documentKind == "file" -> fileTypeBadge(notebook.fileMimeType, notebook.originalFilename)
    isPdf -> "PDF"
    else -> null
}

@Composable
private fun ReadingProgress(progress: Float, modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    Box(modifier.height(3.dp).clip(CircleShape).background(t.ink.copy(alpha = 0.10f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).clip(CircleShape).background(t.accent))
    }
}

/** Plain click with the shared press feedback, for small inline triggers. */
@Composable
private fun Modifier.combinedClickableCompat(onClick: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    return this.combinedClickable(interactionSource = interaction, indication = null, onClick = onClick).pressable(interaction)
}

/** Keeps library content readable on very wide windows. */
internal val LibraryMaxWidth = 1180.dp
internal fun Modifier.libraryWidth() = this.widthIn(max = LibraryMaxWidth)
