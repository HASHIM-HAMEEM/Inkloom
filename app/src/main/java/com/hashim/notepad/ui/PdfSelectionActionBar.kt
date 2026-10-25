package com.hashim.notepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hashim.notepad.ui.icons.AppIcons

/** Primary Copy and Close stay fixed; only secondary tablet actions may scroll. */
@Composable
internal fun PdfSelectionActionBar(
    selectedMarkColor: Int,
    hasSavedMark: Boolean,
    copyEnabled: Boolean = false,
    onColorSelected: (Int) -> Unit,
    onCopy: () -> Unit,
    onHighlight: () -> Unit,
    onUnderline: () -> Unit,
    onStrike: () -> Unit,
    onNote: () -> Unit,
    onSearch: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var moreOpen by remember { mutableStateOf(false) }
    val colors = listOf(
        "Lemon" to 0x66FFF176,
        "Sage" to 0x6681C784,
        "Aqua" to 0x6680DEEA,
        "Coral" to 0x66FF8A65,
        "Lavender" to 0x66B39DDB,
    )
    FloatingPill(
        modifier = modifier.widthIn(max = 720.dp).fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 560.dp
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppButton(
                    text = "Copy",
                    onClick = onCopy,
                    enabled = copyEnabled,
                    modifier = if (compact) Modifier.weight(1f) else Modifier.widthIn(min = 88.dp),
                    kind = ButtonKind.Accent,
                    icon = AppIcons.Copy,
                    size = ButtonSize.Small,
                )
                if (compact) {
                    Box {
                        AppIconButton(
                            AppIcons.More, "More selection actions", onClick = { moreOpen = true }, size = 48.dp,
                        )
                        AppMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                            AppMenuItem("Highlight", onClick = { moreOpen = false; onHighlight() }, icon = AppIcons.Highlighter)
                            AppMenuItem("Underline", onClick = { moreOpen = false; onUnderline() }, icon = AppIcons.Underline)
                            AppMenuItem("Strike", onClick = { moreOpen = false; onStrike() }, icon = AppIcons.Strikethrough)
                            AppMenuItem("Add note", onClick = { moreOpen = false; onNote() }, icon = AppIcons.StickyNote)
                            AppMenuItem("Search selection", onClick = { moreOpen = false; onSearch() }, icon = AppIcons.Search)
                            AppMenuItem("Mark color", onClick = {}, icon = AppIcons.Palette, enabled = false)
                            colors.forEach { (name, argb) ->
                                AppMenuItem(
                                    text = name,
                                    onClick = { moreOpen = false; onColorSelected(argb) },
                                    selected = selectedMarkColor == argb,
                                )
                            }
                            if (hasSavedMark) {
                                AppMenuItem("Delete mark", onClick = { moreOpen = false; onDelete() }, icon = AppIcons.Trash, destructive = true)
                            }
                        }
                    }
                } else {
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        colors.forEach { (name, argb) ->
                            val chosen = selectedMarkColor == argb
                            Box(
                                Modifier.size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(onClickLabel = "Use $name mark color", role = Role.RadioButton) { onColorSelected(argb) }
                                    .semantics { selected = chosen },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.size(28.dp).clip(CircleShape).background(Color(argb))
                                        .border(if (chosen) 2.dp else 1.dp, if (chosen) NotePadTheme.tokens.ink else NotePadTheme.tokens.border, CircleShape),
                                )
                            }
                        }
                        AppTextButton("Highlight", onClick = onHighlight, icon = AppIcons.Highlighter)
                        AppTextButton("Underline", onClick = onUnderline, icon = AppIcons.Underline)
                        AppTextButton("Strike", onClick = onStrike, icon = AppIcons.Strikethrough)
                        AppTextButton("Note", onClick = onNote, icon = AppIcons.StickyNote)
                        AppTextButton("Search", onClick = onSearch, icon = AppIcons.Search)
                        if (hasSavedMark) {
                            AppTextButton("Delete", onClick = onDelete, color = NotePadTheme.tokens.danger, icon = AppIcons.Trash)
                        }
                    }
                }
                AppIconButton(AppIcons.Close, "Close selection", onClick = onClose, size = 48.dp)
            }
        }
    }
}
