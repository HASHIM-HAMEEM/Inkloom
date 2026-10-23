package com.hashim.notepad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hashim.notepad.ui.icons.AppIcons

/*
 * Folio component sheet — part 3: overlays.
 * Dialogs: 28 dp paper card, serif title, quiet body, actions right-aligned.
 * Sheets: 28 dp top radius, slim handle, optional serif header; max 640 dp wide on tablets.
 */

/**
 * Drop-in replacement for Material's AlertDialog with identical slot names, so a call site
 * migrates by renaming `AlertDialog(` to `AppAlertDialog(` and `TextButton` to [AppTextButton].
 */
@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
    maxWidth: Dp = 440.dp,
) {
    val t = NotePadTheme.tokens
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(
        dismissOnBackPress = properties.dismissOnBackPress,
        dismissOnClickOutside = properties.dismissOnClickOutside,
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = properties.decorFitsSystemWindows,
    )) {
        var visible by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { visible = true }
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(Motion.short)) + scaleIn(initialScale = 0.98f, animationSpec = tween(Motion.medium, easing = Motion.emphasized)),
        ) {
            val shape = RoundedCornerShape(Spec.dialogRadius)
            Surface(
                modifier = modifier.padding(horizontal = 20.dp, vertical = 24.dp).widthIn(max = maxWidth).fillMaxWidth().softShadow(shape, 8.dp),
                shape = shape,
                color = t.surface,
                contentColor = t.ink,
                border = BorderStroke(Spec.hairline, t.border),
            ) {
                Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 18.dp)) {
                    if (icon != null) {
                        Box(Modifier.size(44.dp).background(t.accentSoft, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                            CompositionLocalProvider(LocalContentColor provides t.accentInk) { icon() }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    if (title != null) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall.copy(color = t.ink)) { title() }
                        Spacer(Modifier.height(8.dp))
                    }
                    if (text != null) {
                        Box(Modifier.weight(1f, fill = false)) {
                            CompositionLocalProvider(LocalContentColor provides t.ink2) {
                                ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(color = t.ink2)) { text() }
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}

/** Common confirm dialog: title, message, cancel + confirm (danger tone when [destructive]). */
@Composable
fun ConfirmDialog(
    title: String,
    message: String?,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    dismissLabel: String = "Cancel",
    icon: ImageVector? = null,
) {
    val t = NotePadTheme.tokens
    AppAlertDialog(
        onDismissRequest = onDismiss,
        icon = icon?.let { { Icon(it, null, modifier = Modifier.size(22.dp)) } },
        title = { Text(title) },
        text = message?.let { { Text(it) } },
        dismissButton = { AppTextButton(dismissLabel, onDismiss, color = t.ink2) },
        confirmButton = {
            AppButton(confirmLabel, onConfirm, kind = if (destructive) ButtonKind.Danger else ButtonKind.Primary, size = ButtonSize.Small)
        },
    )
}

/** Bottom sheet in the Folio style. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    title: String? = null,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = NotePadTheme.tokens
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        sheetMaxWidth = 640.dp,
        shape = RoundedCornerShape(topStart = Spec.sheetRadius, topEnd = Spec.sheetRadius),
        containerColor = t.surface,
        contentColor = t.ink,
        tonalElevation = 0.dp,
        scrimColor = t.scrim,
        dragHandle = { SheetHandle() },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            if (title != null) SheetHeader(title, subtitle, trailing ?: {
                AppIconButton(AppIcons.Close, "Close $title", onClick = onDismissRequest, size = 48.dp)
            })
            content()
        }
    }
}

@Composable
fun SheetHandle() {
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 36.dp, height = 4.dp).background(NotePadTheme.tokens.borderStrong, CircleShape))
    }
}

/** Serif sheet title with optional subtitle and trailing action. */
@Composable
fun SheetHeader(title: String, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null) {
    val t = NotePadTheme.tokens
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 6.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontFamily = titleFontFamily(title)), color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = t.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) trailing()
    }
}

/** Small quiet label separating groups inside a sheet. */
@Composable
fun SheetSection(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = NotePadTheme.tokens.ink3,
        modifier = modifier.padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 6.dp),
    )
}

/** One action row in a sheet: tinted icon tile, label, optional supporting text and trailing slot. */
@Composable
fun SheetAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    selected: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val fg = when { !enabled -> t.ink3; destructive -> t.danger; else -> t.ink }
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) t.surface2 else Color.Transparent)
            .clickable(interaction, indication = androidx.compose.material3.ripple(color = t.ink), enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(38.dp).background(if (destructive) t.dangerSoft else if (selected) t.accentSoft else t.surface2, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = if (destructive) t.danger else if (selected) t.accentInk else fg, modifier = Modifier.size(19.dp)) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall, color = t.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
    }
}

/** Styled dropdown menu container. */
@Composable
fun AppMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 4.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = NotePadTheme.tokens
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.widthIn(min = 200.dp),
        offset = offset,
        shape = RoundedCornerShape(18.dp),
        containerColor = t.surface,
        tonalElevation = 0.dp,
        shadowElevation = 6.dp,
        border = BorderStroke(Spec.hairline, t.border),
        content = content,
    )
}

/** One menu item. */
@Composable
fun AppMenuItem(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    selected: Boolean = false,
    trailingText: String? = null,
) {
    val t = NotePadTheme.tokens
    val fg = when { !enabled -> t.ink3; destructive -> t.danger; else -> t.ink }
    DropdownMenuItem(
        text = { Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        onClick = onClick,
        enabled = enabled,
        leadingIcon = icon?.let { { Icon(it, null, tint = if (destructive) t.danger else t.ink2, modifier = Modifier.size(18.dp)) } },
        trailingIcon = when {
            selected -> { { Icon(AppIcons.Check, null, tint = t.accentInk, modifier = Modifier.size(18.dp)) } }
            trailingText != null -> { { Text(trailingText, style = MaterialTheme.typography.labelMedium, color = t.ink3) } }
            else -> null
        },
        colors = MenuDefaults.itemColors(textColor = fg, leadingIconColor = t.ink2, trailingIconColor = t.ink3, disabledTextColor = t.ink3),
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = Modifier.heightIn(min = 44.dp).padding(horizontal = 6.dp).clip(RoundedCornerShape(12.dp)),
    )
}

/** Ink snackbar with an accent action. */
@Composable
fun AppSnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    SnackbarHost(hostState, modifier) { data ->
        Snackbar(
            snackbarData = data,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 560.dp),
            shape = RoundedCornerShape(16.dp),
            containerColor = t.ink,
            contentColor = t.bg,
            actionColor = if (t.isDark) LightTokens.accentInk else DarkTokens.accentInk,
            dismissActionContentColor = t.bg.copy(alpha = 0.7f),
        )
    }
}
