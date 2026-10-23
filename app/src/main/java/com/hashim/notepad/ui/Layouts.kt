package com.hashim.notepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import com.hashim.notepad.ui.icons.AppIcons

/*
 * Folio component sheet — part 4: layout.
 * Window classes follow Android's breakpoints (compact < 600 dp <= medium < 840 dp <= expanded).
 */

enum class WindowClass { COMPACT, MEDIUM, EXPANDED;
    val isCompact get() = this == COMPACT
    val isExpanded get() = this == EXPANDED
    /** Horizontal page gutter. */
    val gutter: Dp get() = when (this) { COMPACT -> 20.dp; MEDIUM -> 28.dp; EXPANDED -> 36.dp }
}

fun windowClassFor(widthDp: Float): WindowClass = when {
    widthDp < 600f -> WindowClass.COMPACT
    widthDp < 840f -> WindowClass.MEDIUM
    else -> WindowClass.EXPANDED
}

/** Window class of the current window (multi-window aware: uses the window width, not the device). */
@Composable
@ReadOnlyComposable
fun currentWindowClass(): WindowClass = windowClassFor(LocalConfiguration.current.screenWidthDp.toFloat())

/** Back affordance used by every pushed screen. */
@Composable
fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier, contentDescription: String = "Back") {
    val icon = if (LocalLayoutDirection.current == LayoutDirection.Rtl) AppIcons.ChevronRight else AppIcons.Back
    AppIconButton(icon, contentDescription, onClick, modifier)
}

/**
 * Editorial screen header: optional nav row (back / actions) above a large serif title.
 * Samsung/HyperOS-style: the title sits low enough to be read at a glance, actions stay in reach.
 */
@Composable
fun LargeHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    eyebrow: String? = null,
    navigation: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    horizontalPadding: Dp = 20.dp,
) {
    val t = NotePadTheme.tokens
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navigation != null) { navigation(); Spacer(Modifier.width(8.dp)) }
            Column(Modifier.weight(1f)) {
            if (eyebrow != null) {
                Text(eyebrow, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = t.accentInk)
                Spacer(Modifier.height(4.dp))
            }
            Text(
                title,
                style = MaterialTheme.typography.displaySmall.copy(fontFamily = titleFontFamily(title)),
                color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = t.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            }
            actions()
        }
    }
}

/** 56 dp top bar for pushed screens. Title is left-aligned next to the back button. */
@Composable
fun CompactTopBar(
    title: String?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigation: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    serifTitle: Boolean = false,
) {
    val t = NotePadTheme.tokens
    Row(modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (navigation != null) navigation() else Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            if (title != null) Text(
                title,
                style = if (serifTitle) MaterialTheme.typography.headlineSmall.copy(fontFamily = titleFontFamily(title)) else MaterialTheme.typography.titleMedium.copy(fontFamily = sansTitleFontFamily(title)),
                color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = t.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

/** Section title with an optional trailing text action ("See all"). */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, actionLabel: String? = null, onAction: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val t = NotePadTheme.tokens
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = t.ink, modifier = Modifier.weight(1f).semantics { heading() })
        if (trailing != null) trailing()
        if (actionLabel != null && onAction != null) AppTextButton(actionLabel, onAction, color = t.ink2)
    }
}

/** One UI-style grouped container: rounded surface block of rows with an optional caption. */
@Composable
fun SettingsGroup(modifier: Modifier = Modifier, title: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val t = NotePadTheme.tokens
    Column(modifier.fillMaxWidth()) {
        if (title != null) Text(
            title,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = t.ink3,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp).semantics { heading() },
        )
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.card)).background(t.surface).padding(vertical = 4.dp), content = content)
        if (footer != null) Text(footer, style = MaterialTheme.typography.bodySmall, color = t.ink3, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
    }
}

/** Inset divider between rows inside a [SettingsGroup]. */
@Composable
fun GroupDivider(inset: Dp = 60.dp) {
    Hairline(Modifier.fillMaxWidth().padding(start = inset, end = 16.dp))
}

/** Row inside a [SettingsGroup] or list: icon tile, title/subtitle, trailing slot or chevron. */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    iconBackground: Color? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    showChevron: Boolean = onClick != null && trailing == null,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val fg = when { !enabled -> t.ink3; destructive -> t.danger; else -> t.ink }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.clickable(interaction, indication = androidx.compose.material3.ripple(color = t.ink), enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(Modifier.size(32.dp).background(iconBackground ?: if (destructive) t.dangerSoft else t.surface2, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = iconTint ?: if (destructive) t.danger else t.ink, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = t.ink3, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
        if (showChevron) Icon(
            if (LocalLayoutDirection.current == LayoutDirection.Rtl) AppIcons.ChevronLeft else AppIcons.ChevronRight,
            null, tint = t.ink3, modifier = Modifier.size(18.dp),
        )
    }
}

/** Centered empty state: soft icon disc, serif title, body, optional action. */
@Composable
fun EmptyState(icon: ImageVector, title: String, body: String?, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val t = NotePadTheme.tokens
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).background(t.surface2, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = t.ink2, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, color = t.ink, textAlign = TextAlign.Center)
        if (body != null) {
            Spacer(Modifier.height(8.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = t.ink2, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 340.dp))
        }
        if (action != null) { Spacer(Modifier.height(20.dp)); action() }
    }
}

/** Tinted inline message: offline, sync errors, OCR progress. */
@Composable
fun InlineBanner(
    text: String,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.Neutral,
    icon: ImageVector? = null,
    title: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val (bg, fg) = toneColors(tone)
    val t = NotePadTheme.tokens
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(bg).padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(10.dp)) }
        Column(Modifier.weight(1f)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, color = if (tone == Tone.Neutral) t.ink else fg)
            Text(text, style = MaterialTheme.typography.bodySmall, color = if (tone == Tone.Neutral) t.ink2 else fg)
        }
        if (actionLabel != null && onAction != null) AppTextButton(actionLabel, onAction, color = if (tone == Tone.Neutral) t.ink else fg)
    }
}

/** Small spinner. */
@Composable
fun AppSpinner(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color? = null) {
    CircularProgressIndicator(
        modifier = modifier.size(size),
        color = color ?: NotePadTheme.tokens.ink2,
        strokeWidth = 2.dp,
        trackColor = Color.Transparent,
        strokeCap = StrokeCap.Round,
    )
}

/** Thin rounded progress bar; indeterminate when [progress] is null. */
@Composable
fun AppProgressBar(progress: Float?, modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    if (progress == null) {
        LinearProgressIndicator(modifier = modifier.fillMaxWidth().height(4.dp).clip(CircleShape), color = t.accent, trackColor = t.surface3, strokeCap = StrokeCap.Round)
    } else {
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
            color = t.accent, trackColor = t.surface3, strokeCap = StrokeCap.Round,
            gapSize = 0.dp, drawStopIndicator = {},
        )
    }
}

/** Centered loading state for whole panes. */
@Composable
fun LoadingState(label: String?, modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    Column(modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppSpinner(size = 24.dp)
        if (label != null) Text(label, style = MaterialTheme.typography.bodyMedium, color = t.ink2)
    }
}

/** Full-width hairline rule in the theme's border colour. */
@Composable
fun AppDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(Spec.hairline).background(NotePadTheme.tokens.border))
}
