package com.hashim.notepad.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hashim.notepad.data.Folder
import com.hashim.notepad.sync.SyncState
import com.hashim.notepad.ui.icons.AppIcons

enum class LibraryView { LIST, GRID }
data class SidebarRecent(val id: String, val title: String, val pageIndex: Int)

@Composable
fun AppSidebar(
    screen: Screen,
    onNavigate: (Screen) -> Unit,
    folders: List<Folder>,
    folderCounts: Map<String?, Int>,
    selectedFolderId: String,
    onSelectFolder: (String) -> Unit,
    onAddFolder: () -> Unit,
    recents: List<SidebarRecent>,
    onOpenRecent: (SidebarRecent) -> Unit,
    onNew: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    collapsed: Boolean,
    onToggleCollapsed: () -> Unit,
    modifier: Modifier = Modifier,
    expandedWidth: Dp = 280.dp,
    syncLabel: String? = null,
    syncState: SyncState? = null,
    onSubjectActions: (Folder) -> Unit = {},
) {
    val t = NotePadTheme.tokens
    val width = if (collapsed) 72.dp else expandedWidth
    val selectedLibrary = screen == Screen.Notebooks || screen is Screen.Pages || screen is Screen.Read
    Box(modifier.width(width).fillMaxHeight().background(t.sidebar)) {
        if (collapsed) {
            NavRail(
                items = listOf(
                    NavItem("Library", AppIcons.Library, selectedLibrary) { onNavigate(Screen.Notebooks) },
                    NavItem("Search", AppIcons.Search, screen == Screen.Search) { onNavigate(Screen.Search) },
                ),
                modifier = Modifier.statusBarsPadding(),
                bottom = {
                    ToolCell(AppIcons.Settings, "Settings", onClick = onSettings)
                    ToolCell(AppIcons.PanelLeftOpen, "Expand sidebar", onClick = onToggleCollapsed)
                },
            )
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val compactHeight = maxHeight < 500.dp
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 14.dp)) {
            // Keep account/settings access outside the scroll region. On short windows the
            // upper chrome scrolls too; on normal windows only subjects/recents scroll.
            Column(Modifier.weight(1f).then(if (compactHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                BrandMark(size = 30.dp)
                Spacer(Modifier.width(10.dp))
                Text("Inkloom", style = MaterialTheme.typography.titleMedium, color = t.ink, modifier = Modifier.weight(1f))
                AppIconButton(AppIcons.PanelLeftClose, "Collapse sidebar", onClick = onToggleCollapsed, size = 40.dp, glyphSize = 18.dp, tint = t.ink2)
            }
            Spacer(Modifier.height(16.dp))
            AppButton("New notebook", onClick = onNew, kind = ButtonKind.Accent, icon = AppIcons.Plus, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            SidebarRow(AppIcons.FileUp, "Import file", selected = false, onClick = onImport)
            SidebarRow(AppIcons.Search, "Search", selected = screen == Screen.Search, onClick = { onNavigate(Screen.Search) })
            Spacer(Modifier.height(16.dp))
            SidebarSection("Workspace")
            SidebarRow(AppIcons.Library, "Library", selected = selectedLibrary && selectedFolderId == ALL_FOLDERS, onClick = { onSelectFolder(ALL_FOLDERS); onNavigate(Screen.Notebooks) })
            Column(if (compactHeight) Modifier else Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Spacer(Modifier.height(18.dp)); SidebarSection("Subjects")
                if (LocalLibraryDragState.current?.item != null) {
                    Box(Modifier.librarySubjectDropTarget("sidebar-none", null, "No subject", priority = 100)) {
                        SidebarRow(AppIcons.Inbox, "No subject", selected = false, onClick = {})
                    }
                }
                folders.forEach { folder ->
                    Box(Modifier.librarySubjectDropTarget("sidebar-${folder.id}", folder.id, folder.name, priority = 100)) {
                        SidebarRow(AppIcons.FolderOpen, folder.name, selected = selectedLibrary && selectedFolderId == folder.id,
                            trailing = folderCounts[folder.id]?.toString(), onClick = { onSelectFolder(folder.id); onNavigate(Screen.Notebooks) },
                            onLongClick = { onSubjectActions(folder) }, onLongClickLabel = "Manage subject ${folder.name}")
                    }
                }
                SidebarRow(AppIcons.FolderPlus, "New subject", selected = false, muted = true, onClick = onAddFolder)
                if (recents.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp)); SidebarSection("Recent")
                    recents.forEach { recent -> SidebarRow(null, recent.title, selected = false, onClick = { onOpenRecent(recent) }) }
                }
            }
            }
            Hairline(Modifier.padding(vertical = 8.dp))
            SidebarRow(AppIcons.Settings, "Settings", selected = screen == Screen.Settings || screen == Screen.Account, onClick = onSettings)
            }
        }
    }
}

@Composable private fun SidebarSection(text: String) = Text(text, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = NotePadTheme.tokens.ink3, modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp))

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SidebarRow(
    icon: ImageVector?,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: String? = null,
    dot: Color? = null,
    muted: Boolean = false,
    status: SyncState? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (selected) t.accentSoft else Color.Transparent, tween(Motion.medium), label = "sidebarRow")
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(fill).combinedClickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel).semantics { this.selected = selected; role = Role.Button }.pressable(interaction).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        when { icon != null -> Icon(icon, null, tint = if (selected) t.accentInk else if (muted) t.ink3 else t.ink2, modifier = Modifier.size(19.dp)); dot != null -> Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(8.dp).clip(CircleShape).background(dot)) }; else -> Spacer(Modifier.width(0.dp)) }
        if (icon != null || dot != null) Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal), color = if (selected) t.accentInk else if (muted) t.ink3 else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = t.ink3) }
        if (status != null) SyncStatusDot(status)
        if (onLongClick != null) AppIconButton(AppIcons.MoreVertical, onLongClickLabel,
            onClick = onLongClick, size = 36.dp, glyphSize = 16.dp, tint = t.ink3)
    }
}

@Composable
private fun SyncStatusDot(state: SyncState) {
    val t = NotePadTheme.tokens
    val color = when (state) {
        SyncState.IDLE -> t.success
        SyncState.SYNCING -> t.accent
        SyncState.ERROR -> t.danger
        SyncState.OFFLINE, SyncState.NEEDS_KEY -> t.warning
        SyncState.SIGNED_OUT, SyncState.DISABLED -> t.ink3
    }
    val reducedMotion = rememberReducedMotion()
    val pulse = if (state == SyncState.SYNCING && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "syncPulse")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "syncPulseAlpha",
        ).value
    } else 1f
    Box(
        Modifier.padding(start = 8.dp).size(8.dp).clip(CircleShape).background(color.copy(alpha = pulse)),
    )
}

@Composable
fun PhoneTopBar(title: String, subtitle: String?, onMenu: () -> Unit, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit) {
    val t = NotePadTheme.tokens
    Row(modifier.fillMaxWidth().height(58.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIconButton(AppIcons.Menu, "Open navigation", onClick = onMenu, size = 44.dp)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium.copy(fontFamily = titleFontFamily(title), fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = t.ink3, maxLines = 1) }
        }
        actions()
    }
}

@Composable
fun ComposerSearch(placeholder: String, onSearch: () -> Unit, onNew: () -> Unit, onImport: () -> Unit, modifier: Modifier = Modifier, height: Dp = 56.dp) {
    SearchPill(placeholder, onSearch, modifier = modifier.height(height), elevated = true, trailing = { AppIconButton(AppIcons.Search, "Search", onClick = onSearch, size = 42.dp, glyphSize = 19.dp, filled = true) })
}

@Composable
fun ViewToggle(view: LibraryView, onChange: (LibraryView) -> Unit, modifier: Modifier = Modifier) {
    AppSegmented(listOf("List", "Grid"), if (view == LibraryView.LIST) 0 else 1, icons = listOf(AppIcons.List, AppIcons.Grid), iconOnly = true, onSelect = { onChange(if (it == 0) LibraryView.LIST else LibraryView.GRID) }, modifier = modifier)
}
