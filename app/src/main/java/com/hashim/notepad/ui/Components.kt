package com.hashim.notepad.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hashim.notepad.ui.icons.AppIcons
import kotlin.math.abs

/*
 * Folio component sheet — part 1: buttons, pills, chips, navigation.
 * Every screen composes these so sizes, pressed/disabled states and motion are defined once.
 * See Inputs.kt, Overlays.kt and Layouts.kt for the rest of the system.
 */

object Spec {
    val pillHeight = 48.dp
    val navPillHeight = 64.dp
    val toolCell = 40.dp
    val hit = 48.dp
    val glyph = 20.dp
    val buttonRadius = 12.dp
    val cellRadius = 12.dp
    val coverRadius = Radius.cover
    val dialogRadius = 24.dp
    val sheetRadius = Radius.sheet
    val hairline = 1.dp
    /** Elevation of floating chrome (pills, docks). Shadows are tinted by [Tokens.shadow]. */
    val pillShadow = 3.dp
    val minTouch = 48.dp
}

/** Soft, warm-tinted shadow. Use instead of Material elevation so shadows never look grey and heavy. */
fun Modifier.softShadow(shape: Shape, elevation: Dp = Spec.pillShadow): Modifier = composed {
    val t = NotePadTheme.tokens
    if (elevation <= 0.dp) this else shadow(elevation, shape, clip = false, ambientColor = t.shadow, spotColor = t.shadow)
}

/** Press feedback shared by every tappable element: a quick spring to 0.97 scale. */
fun Modifier.pressable(interaction: MutableInteractionSource, enabled: Boolean = true, pressedScale: Float = Motion.pressScale): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val reducedMotion = rememberReducedMotion()
    val scale by animateFloatAsState(
        if (pressed && enabled && !reducedMotion) pressedScale else 1f,
        if (reducedMotion) androidx.compose.animation.core.snap() else Motion.snappy(),
        label = "pressScale",
    )
    graphicsLayer { scaleX = scale; scaleY = scale }
}

/** The floating pill: surface + hairline + soft shadow, full radius. Toolbars, docks and title pills use it. */
@Composable
fun FloatingPill(
    modifier: Modifier = Modifier,
    height: Dp = Spec.pillHeight,
    contentPadding: PaddingValues = PaddingValues(horizontal = 4.dp),
    flat: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val t = NotePadTheme.tokens
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier.height(height).then(if (flat) Modifier else Modifier.softShadow(shape)),
        shape = shape,
        color = if (flat) Color.Transparent else t.surface,
        contentColor = t.ink,
        border = if (flat) null else BorderStroke(Spec.hairline, t.border),
    ) {
        Row(Modifier.padding(contentPadding), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

/**
 * A 40 dp tool cell with a 44 dp hit target. Selected = accent-soft capsule with accent glyph
 * (the accent marks the active tool). [indicator] draws the current ink colour as a dot.
 */
@Composable
fun ToolCell(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    tint: Color? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    indicator: Color? = null,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill by animateColorAsState(
        when { selected -> t.accentSoft; pressed && enabled -> t.surface3; else -> Color.Transparent },
        tween(if (pressed) Motion.press else Motion.medium, easing = Motion.emphasized), label = "fill",
    )
    val glyph = when {
        !enabled -> t.ink3.copy(alpha = 0.5f)
        tint != null -> tint
        selected -> t.accentInk
        else -> t.ink2
    }
    Box(
        modifier
            .size(Spec.hit)
            .clip(RoundedCornerShape(Spec.cellRadius + 2.dp))
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .pressable(interaction, enabled, 0.92f),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(Spec.toolCell).background(fill, RoundedCornerShape(Spec.cellRadius)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription, tint = glyph, modifier = Modifier.size(Spec.glyph))
            if (indicator != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 3.dp)
                        .size(width = 12.dp, height = 3.dp)
                        .background(indicator, CircleShape),
                )
            }
        }
    }
}

/** Thin vertical divider between groups inside a pill. */
@Composable
fun PillDivider() {
    Box(Modifier.padding(horizontal = 6.dp).width(1.dp).height(22.dp).background(NotePadTheme.tokens.border))
}

/** A stand-alone round 44 dp floating button (back, search over a canvas). */
@Composable
fun PillIconButton(icon: ImageVector, contentDescription: String, modifier: Modifier = Modifier, tint: Color? = null, flat: Boolean = false, onClick: () -> Unit) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier.size(Spec.hit).then(if (flat) Modifier else Modifier.softShadow(CircleShape, 8.dp)).pressable(interaction),
        shape = CircleShape,
        color = if (flat) Color.Transparent else t.surface,
        contentColor = tint ?: t.ink,
        border = if (flat) null else BorderStroke(Spec.hairline, t.border),
        onClick = onClick,
        interactionSource = interaction,
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription, modifier = Modifier.size(Spec.glyph)) }
    }
}

enum class ButtonKind { Primary, Accent, Tonal, Outlined, Ghost, Danger }
enum class ButtonSize(val height: Dp, val padH: Dp, val icon: Dp) { Small(36.dp, 14.dp, 16.dp), Regular(48.dp, 20.dp, 18.dp), Large(56.dp, 24.dp, 20.dp) }

/**
 * Full-pill button. Primary = ink fill (quiet, confident), Accent = the one hero action on a screen,
 * Tonal = muted fill, Outlined = hairline, Ghost = text only, Danger = destructive.
 */
@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    size: ButtonSize = ButtonSize.Regular,
    loading: Boolean = false,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val (container, content, border) = when {
        !enabled -> Triple(if (kind == ButtonKind.Ghost) Color.Transparent else t.surface2, t.ink3, null)
        kind == ButtonKind.Primary -> Triple(t.ink, t.bg, null)
        kind == ButtonKind.Accent -> Triple(t.accent, t.onAccent, null)
        kind == ButtonKind.Tonal -> Triple(t.surface2, t.ink, null)
        kind == ButtonKind.Outlined -> Triple(Color.Transparent, t.ink, BorderStroke(Spec.hairline, t.borderStrong))
        kind == ButtonKind.Danger -> Triple(t.dangerSoft, t.danger, null)
        else -> Triple(Color.Transparent, t.ink, null)
    }
    Surface(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.defaultMinSize(minHeight = size.height.coerceAtLeast(Spec.minTouch)).pressable(interaction, enabled && !loading),
        shape = RoundedCornerShape(Spec.buttonRadius),
        color = container,
        contentColor = content,
        border = border,
        interactionSource = interaction,
    ) {
        Row(
            Modifier.padding(horizontal = size.padH),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) AppSpinner(size = size.icon, color = content)
            else if (icon != null) Icon(icon, null, modifier = Modifier.size(size.icon))
            Text(
                text,
                style = if (size == ButtonSize.Small) MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                else MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Ghost text button (dialog actions, inline links). Replaces Material's TextButton. */
@Composable
fun AppTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color? = null,
    icon: ImageVector? = null,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val fg = when { !enabled -> t.ink3; color != null -> color; else -> t.ink }
    Row(
        modifier
            .defaultMinSize(minHeight = Spec.minTouch)
            .clip(RoundedCornerShape(10.dp))
            .clickable(interaction, indication = ripple(color = fg), enabled = enabled, role = Role.Button, onClick = onClick)
            .pressable(interaction, enabled)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1)
    }
}

/** Round ghost icon button with a 44 dp target. [filled] gives it a muted backing; [selected] the accent capsule. */
@Composable
fun AppIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color? = null,
    size: Dp = Spec.hit,
    filled: Boolean = false,
    selected: Boolean = false,
    glyphSize: Dp = Spec.glyph,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val hitSize = size.coerceAtLeast(Spec.minTouch)
    val pressed by interaction.collectIsPressedAsState()
    val bg by animateColorAsState(
        when {
            selected -> t.accentSoft
            pressed -> t.surface3
            filled -> t.surface2
            else -> Color.Transparent
        },
        tween(if (pressed) Motion.press else Motion.medium), label = "iconBtn",
    )
    val fg = when { !enabled -> t.ink3.copy(alpha = 0.5f); tint != null -> tint; selected -> t.accentInk; else -> t.ink }
    Box(
        modifier
            .size(hitSize)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription; this.selected = selected }
            .pressable(interaction, enabled, 0.9f),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = fg, modifier = Modifier.size(glyphSize)) }
}

/** Filter chip. Unselected = muted fill, selected = ink fill. Optional colour dot and count. */
@Composable
@OptIn(ExperimentalFoundationApi::class)
fun AppChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
    dot: Color? = null,
    count: Int? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val container by animateColorAsState(if (selected) t.accentSoft else t.surface, tween(Motion.medium, easing = Motion.emphasized), label = "chipBg")
    val content by animateColorAsState(if (selected) t.accentInk else t.ink2, tween(Motion.medium, easing = Motion.emphasized), label = "chipFg")
    val chipModifier = modifier.heightIn(min = Spec.minTouch).semantics { this.selected = selected; role = Role.Tab }.pressable(interaction)
    val chipBorder = BorderStroke(1.dp, if (selected) t.accent.copy(alpha = 0.32f) else t.border)
    val body: @Composable () -> Unit = {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (leading != null) Icon(leading, null, modifier = Modifier.size(16.dp))
            if (dot != null) Box(Modifier.size(8.dp).background(dot, CircleShape))
            Text(text, style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
            if (count != null) Text(count.toString(), style = MaterialTheme.typography.labelMedium, color = content.copy(alpha = 0.6f))
        }
    }
    if (onLongClick == null) {
        Surface(onClick = onClick, modifier = chipModifier, shape = CircleShape, color = container,
            contentColor = content, border = chipBorder, interactionSource = interaction, content = body)
    } else {
        // A clickable Surface nested inside a parent long-press detector consumes the
        // subject gesture. This non-clickable Surface owns exactly one combined handler.
        Surface(modifier = chipModifier.minimumInteractiveComponentSize().combinedClickable(
            interactionSource = interaction, indication = null, role = Role.Tab,
            onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel,
        ), shape = CircleShape, color = container, contentColor = content, border = chipBorder, content = body)
    }
}

/** Small section label (sentence case, quiet). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = NotePadTheme.tokens.ink3, modifier = modifier)
}

/** Popover card anchored to a tool: surface, 20 dp radius, hairline, soft shadow. */
@Composable
fun PopoverCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val t = NotePadTheme.tokens
    val shape = RoundedCornerShape(Radius.lg)
    Surface(
        modifier = modifier.softShadow(shape, 16.dp),
        shape = shape,
        color = t.surface,
        contentColor = t.ink,
        border = BorderStroke(Spec.hairline, t.border),
    ) { content() }
}

/** Plain hairline separator (give it a width, e.g. fillMaxWidth()). */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.height(Spec.hairline).background(NotePadTheme.tokens.border))
}

/** Vertical hairline separator (give it a height). */
@Composable
fun VerticalHairline(modifier: Modifier = Modifier) {
    Box(modifier.width(Spec.hairline).background(NotePadTheme.tokens.border))
}

/** Thumbnail frame for covers and page previews: page colour, 12 dp radius, hairline, small soft shadow. */
@Composable
fun CoverFrame(modifier: Modifier = Modifier, elevation: Dp = 3.dp, content: @Composable () -> Unit) {
    val t = NotePadTheme.tokens
    val shape = RoundedCornerShape(Spec.coverRadius)
    Box(
        modifier
            .softShadow(shape, elevation)
            .clip(shape)
            .background(t.page)
            .border(Spec.hairline, t.border, shape),
    ) { content() }
}

/** A recognizable notebook symbol, not a decorative initial or copied product logo. */
@Composable
fun BrandMark(modifier: Modifier = Modifier, size: Dp = 32.dp) {
    val t = NotePadTheme.tokens
    Box(modifier.size(size).background(t.accent, RoundedCornerShape(size * 0.3f)), contentAlignment = Alignment.Center) {
        Icon(AppIcons.Notebook, null, tint = t.onAccent, modifier = Modifier.size(size * 0.6f))
    }
}

/** One destination in the rail, sidebar or bottom navigation. */
data class NavItem(val label: String, val icon: ImageVector, val selected: Boolean, val onClick: () -> Unit)

/** Phone navigation: a floating 64 dp pill; the selected destination gets a muted capsule. */
@Composable
fun BottomNavPill(items: List<NavItem>, modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    FloatingPill(modifier, height = Spec.navPillHeight, contentPadding = PaddingValues(horizontal = 6.dp)) {
        items.forEach { item ->
            val interaction = remember { MutableInteractionSource() }
            val capsule by animateColorAsState(if (item.selected) t.surface2 else Color.Transparent, tween(Motion.medium, easing = Motion.emphasized), label = "capsule")
            Column(
                Modifier
                    .weight(1f)
                    .height(Spec.navPillHeight - 12.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(capsule)
                    .clickable(interaction, indication = null, role = Role.Tab, onClick = item.onClick)
                    .semantics { selected = item.selected }
                    .pressable(interaction),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(item.icon, item.label, tint = if (item.selected) t.ink else t.ink3, modifier = Modifier.size(20.dp))
                Spacer(Modifier.height(3.dp))
                Text(
                    item.label,
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp, fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium),
                    color = if (item.selected) t.ink else t.ink3,
                )
            }
        }
    }
}

/** Tablet navigation: an 80 dp rail with the brand mark on top and an optional bottom slot. */
@Composable
fun NavRail(items: List<NavItem>, modifier: Modifier = Modifier, bottom: (@Composable () -> Unit)? = null) {
    val t = NotePadTheme.tokens
    Column(
        modifier.width(80.dp).fillMaxHeight().background(t.sidebar).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandMark(size = 36.dp)
        Spacer(Modifier.height(28.dp))
        items.forEach { item ->
            val interaction = remember { MutableInteractionSource() }
            val fill by animateColorAsState(if (item.selected) t.surface3 else Color.Transparent, tween(Motion.medium, easing = Motion.emphasized), label = "railFill")
            Column(
                Modifier
                    .width(72.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(interaction, indication = null, role = Role.Tab, onClick = item.onClick)
                    .semantics { selected = item.selected }
                    .pressable(interaction)
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(width = 52.dp, height = 32.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(item.icon, item.label, tint = if (item.selected) t.ink else t.ink2, modifier = Modifier.size(Spec.glyph))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    item.label,
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp, fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium),
                    color = if (item.selected) t.ink else t.ink3,
                )
            }
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.weight(1f))
        bottom?.invoke()
    }
}

/** Primary floating action: 56 dp accent circle, or an extended pill when [text] is given. */
@Composable
fun AppFab(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, text: String? = null) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val shape = CircleShape
    Surface(
        onClick = onClick,
        modifier = modifier.height(56.dp).then(if (text == null) Modifier.width(56.dp) else Modifier)
            .softShadow(shape, 4.dp).semantics { this.contentDescription = contentDescription }.pressable(interaction),
        shape = shape,
        color = t.accent,
        contentColor = t.onAccent,
        interactionSource = interaction,
    ) {
        Row(
            Modifier.padding(horizontal = if (text == null) 0.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        ) {
            Icon(icon, null, modifier = Modifier.size(22.dp))
            if (text != null) Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
        }
    }
}

enum class Tone { Neutral, Accent, Success, Warning, Danger }

@Composable
internal fun toneColors(tone: Tone): Pair<Color, Color> {
    val t = NotePadTheme.tokens
    return when (tone) {
        Tone.Neutral -> t.surface2 to t.ink2
        Tone.Accent -> t.accentSoft to t.accentInk
        Tone.Success -> t.successSoft to t.success
        Tone.Warning -> t.warningSoft to t.warning
        Tone.Danger -> t.dangerSoft to t.danger
    }
}

/** Small status pill: "PDF", "3 pending", "Synced". */
@Composable
fun StatusBadge(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.Neutral, icon: ImageVector? = null) {
    val (bg, fg) = toneColors(tone)
    Row(
        modifier.height(22.dp).background(bg, CircleShape).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(12.dp))
        Text(text, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp), color = fg, maxLines = 1)
    }
}

/** Colour swatch for ink/paper/subject pickers. Selected = ink ring with a paper gap. */
@Composable
fun ColorSwatch(color: Color, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 32.dp, contentDescription: String? = null) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val ring by animateColorAsState(if (selected) t.ink else Color.Transparent, tween(Motion.medium), label = "swatchRing")
    val needsEdge = abs(color.luminance() - t.surface.luminance()) < 0.08f
    Box(
        modifier
            .size((size + 10.dp).coerceAtLeast(Spec.minTouch))
            .clip(CircleShape)
            .border(2.dp, ring, CircleShape)
            .clickable(interaction, indication = null, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected; if (contentDescription != null) this.contentDescription = contentDescription }
            .pressable(interaction, pressedScale = 0.9f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size)
                .background(color, CircleShape)
                .then(if (needsEdge) Modifier.border(1.dp, t.borderStrong, CircleShape) else Modifier),
        )
    }
}

/** Initials avatar. */
@Composable
fun Avatar(text: String, modifier: Modifier = Modifier, size: Dp = 36.dp) {
    val t = NotePadTheme.tokens
    val initials = text.trim().split(Regex("[\\s@._-]+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    Box(modifier.size(size).background(t.surface3, CircleShape), contentAlignment = Alignment.Center) {
        Text(initials, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.38f).sp), color = t.ink)
    }
}
