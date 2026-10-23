package com.hashim.notepad.ui.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hashim.notepad.ui.*
import com.hashim.notepad.ui.icons.AppIcons

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryControls() {
    val t = NotePadTheme.tokens
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        LargeHeader(
            title = "Library",
            subtitle = "24 notebooks · 3 folders",
            navigation = { AppIconButton(AppIcons.PanelLeft, "Folders", {}) },
            actions = { AppIconButton(AppIcons.Search, "Search", {}); AppIconButton(AppIcons.MoreVertical, "More", {}) },
        )
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("New notebook", {}, icon = AppIcons.Plus)
                AppButton("Import PDF", {}, kind = ButtonKind.Accent, icon = AppIcons.FileUp)
                AppButton("Tonal", {}, kind = ButtonKind.Tonal)
                AppButton("Outlined", {}, kind = ButtonKind.Outlined)
                AppButton("Delete", {}, kind = ButtonKind.Danger, size = ButtonSize.Small, icon = AppIcons.Trash)
                AppButton("Small", {}, size = ButtonSize.Small)
                AppTextButton("Cancel", {}, color = t.ink2)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppChip("All", true, {}, count = 24)
                AppChip("PDFs", false, {})
                AppChip("Biology", false, {}, dot = Color(0xFF5F8A4E))
                AppChip("Starred", false, {}, leading = AppIcons.Star)
            }
            SearchPill("Search notes, PDFs and handwriting", {})
            AppSearchField("photosynthesis", {}, placeholder = "Search")
            AppTextField("Organic Chemistry", {}, label = "Notebook name")
            AppTextField("", {}, label = "Folder", placeholder = "e.g. Semester 2", supportingText = "Folders group notebooks in the sidebar")
            AppTextField("ab", {}, label = "Password", isError = true, supportingText = "At least 8 characters")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AppSwitch(true, {}); AppSwitch(false, {}); AppCheckbox(true, {}); AppCheckbox(false, {}); AppRadio(true, {}); AppRadio(false, {})
                AppSegmented(listOf("Grid", "List"), 0, {}, icons = listOf(AppIcons.Grid, AppIcons.List), modifier = Modifier.width(150.dp), iconOnly = true)
            }
            AppSegmented(listOf("System", "Light", "Dark", "Paper"), 1, {}, modifier = Modifier.fillMaxWidth())
            AppSlider(0.4f, {})
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusBadge("PDF"); StatusBadge("3 pending", tone = Tone.Warning, icon = AppIcons.Clock)
                StatusBadge("Synced", tone = Tone.Success, icon = AppIcons.CloudCheck); StatusBadge("Failed", tone = Tone.Danger)
                StatusBadge("New", tone = Tone.Accent)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SUBJECT_COLORS.take(6).forEachIndexed { i, (hex, name) ->
                    ColorSwatch(Color(android.graphics.Color.parseColor(hex)), i == 0, {}, size = 26.dp, contentDescription = name)
                }
                Spacer(Modifier.width(8.dp)); Avatar("Hashim Hameem")
            }
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            BottomNavPill(
                listOf(
                    NavItem("Library", AppIcons.Library, true) {},
                    NavItem("Search", AppIcons.Search, false) {},
                    NavItem("Settings", AppIcons.Settings, false) {},
                ),
                Modifier.padding(end = 76.dp),
            )
            AppFab(AppIcons.Plus, "New", {}, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
fun GalleryLists() {
    val t = NotePadTheme.tokens
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CompactTopBar("Settings", navigation = { BackButton({}) }, actions = { AppIconButton(AppIcons.Help, "Help", {}) })
        FloatingPill(Modifier.align(Alignment.CenterHorizontally)) {
            ToolCell(AppIcons.Pen, "Pen", selected = true, onClick = {}, indicator = Color(0xFF3E6FB0))
            ToolCell(AppIcons.Highlighter, "Highlighter", onClick = {})
            ToolCell(AppIcons.Eraser, "Eraser", onClick = {})
            ToolCell(AppIcons.Lasso, "Lasso", onClick = {})
            ToolCell(AppIcons.Type, "Text", onClick = {})
            ToolCell(AppIcons.Shapes, "Shapes", onClick = {})
            PillDivider()
            ToolCell(AppIcons.Undo, "Undo", onClick = {})
            ToolCell(AppIcons.Redo, "Redo", enabled = false, onClick = {})
        }
        SettingsGroup(title = "Appearance") {
            SettingsRow("Theme", subtitle = "Light", icon = AppIcons.SunMoon, onClick = {})
            GroupDivider()
            SettingsRow("Use wallpaper colours", subtitle = "Android 12+", icon = AppIcons.Palette, trailing = { AppSwitch(false, {}) })
            GroupDivider()
            SettingsRow("Reduce motion", icon = AppIcons.Gauge, trailing = { AppSwitch(true, {}) })
        }
        SettingsGroup(title = "Account", footer = "Notes are end-to-end encrypted before upload.") {
            SettingsRow("hashim@example.com", subtitle = "Signed in · last sync 2 min ago", trailing = { StatusBadge("Synced", tone = Tone.Success) })
            GroupDivider()
            SettingsRow("Sign out", icon = AppIcons.LogOut, destructive = true, onClick = {})
        }
        InlineBanner("You're offline. Changes are saved on this device and will sync later.", icon = AppIcons.WifiOff, tone = Tone.Warning)
        InlineBanner("Recognising handwriting… 12 of 40 pages", icon = AppIcons.ScanText, tone = Tone.Accent, actionLabel = "Hide", onAction = {})
        Surface(shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = t.surface, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 6.dp)) {
                SheetHandle()
                SheetHeader("Organic Chemistry", subtitle = "48 pages · edited today")
                SheetAction(AppIcons.Edit, "Rename", {})
                SheetAction(AppIcons.FolderOpen, "Move to folder", {}, supporting = "Currently in Semester 2")
                SheetAction(AppIcons.Share, "Export", {})
                SheetAction(AppIcons.Trash, "Delete notebook", {}, destructive = true)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryIconsAndEmpty() {
    val t = NotePadTheme.tokens
    val icons = listOf(
        AppIcons.Pen, AppIcons.Pencil, AppIcons.Highlighter, AppIcons.Eraser, AppIcons.Lasso, AppIcons.Type, AppIcons.Shapes, AppIcons.Ruler,
        AppIcons.Hand, AppIcons.Image, AppIcons.Mic, AppIcons.StickyNote, AppIcons.Undo, AppIcons.Redo, AppIcons.Layers, AppIcons.Bookmark,
        AppIcons.Library, AppIcons.Notebook, AppIcons.NotebookPen, AppIcons.FileText, AppIcons.Folder, AppIcons.FolderPlus, AppIcons.Search, AppIcons.Settings,
        AppIcons.Cloud, AppIcons.CloudOff, AppIcons.Refresh, AppIcons.Share, AppIcons.Download, AppIcons.Upload, AppIcons.Trash, AppIcons.Copy,
        AppIcons.ScanText, AppIcons.Sparkles, AppIcons.Languages, AppIcons.SpellCheck, AppIcons.Play, AppIcons.Pause, AppIcons.Record, AppIcons.Lock,
    )
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(20.dp)) {
        Text("Icons", style = MaterialTheme.typography.headlineMedium, color = t.ink)
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            icons.forEach { Box(Modifier.size(40.dp).background(t.surface, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Icon(it, null, tint = t.ink, modifier = Modifier.size(20.dp)) } }
        }
        Spacer(Modifier.height(20.dp))
        Text("Type scale", style = MaterialTheme.typography.labelMedium, color = t.ink3)
        Text("Display — Field notes", style = MaterialTheme.typography.displaySmall, color = t.ink)
        Text("Headline — Lecture 12: Enzymes", style = MaterialTheme.typography.headlineSmall, color = t.ink)
        Text("Title — 48 pages · PDF", style = MaterialTheme.typography.titleMedium, color = t.ink)
        Text("Body — Handwriting is recognised on-device and becomes searchable.", style = MaterialTheme.typography.bodyMedium, color = t.ink2)
        Text("Meta — Edited 2 hours ago", style = MaterialTheme.typography.bodySmall, color = t.ink3)
        EmptyState(
            AppIcons.NotebookPen, "Start your first notebook", "Write with a stylus, import a PDF, or scan paper pages. Everything stays on this device until you sync.",
            action = { AppButton("New notebook", {}, icon = AppIcons.Plus, kind = ButtonKind.Accent) },
        )
    }
}

@Composable
fun GalleryDialog() {
    GalleryLists()
    ConfirmDialog(
        title = "Delete “Organic Chemistry”?",
        message = "48 pages, audio recordings and recognised text will be removed from this device. Synced copies are deleted on the next sync.",
        confirmLabel = "Delete", onConfirm = {}, onDismiss = {}, destructive = true, icon = AppIcons.Trash,
    )
}
