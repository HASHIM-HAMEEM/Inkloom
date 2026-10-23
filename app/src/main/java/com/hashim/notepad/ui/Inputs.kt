package com.hashim.notepad.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hashim.notepad.ui.icons.AppIcons

/*
 * Folio component sheet — part 2: inputs.
 * Fields are soft filled shapes with the label above (no floating Material labels); focus draws a
 * 1.5 dp ink outline; errors switch the outline and helper text to the danger tone.
 */

@Composable
private fun FieldFrame(
    focused: Boolean,
    isError: Boolean,
    enabled: Boolean,
    label: String?,
    supportingText: String?,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val t = NotePadTheme.tokens
    Column(modifier) {
        if (label != null) {
            Text(label, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = if (isError) t.danger else t.ink2)
            Spacer(Modifier.height(6.dp))
        }
        content()
        if (supportingText != null) {
            Spacer(Modifier.height(6.dp))
            Text(supportingText, style = MaterialTheme.typography.bodySmall, color = if (isError) t.danger else t.ink3)
        }
    }
}

@Composable
private fun fieldBorder(focused: Boolean, isError: Boolean): Pair<Dp, Color> {
    val t = NotePadTheme.tokens
    val color by animateColorAsState(
        when { isError -> t.danger; focused -> t.accent; else -> t.border },
        tween(Motion.short), label = "fieldBorder",
    )
    return (if (isError || focused) 1.5.dp else 1.dp) to color
}

/** Soft filled text field (String value). Drop-in for OutlinedTextField: label sits above the field. */
@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    supportingText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    autoFocus: Boolean = false,
    textStyle: TextStyle? = null,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focus = remember { FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val (bw, bc) = fieldBorder(focused, isError)
    FieldFrame(focused, isError, enabled, label, supportingText, modifier) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            enabled = enabled,
            readOnly = readOnly,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            interactionSource = interaction,
            cursorBrush = SolidColor(t.accent),
            textStyle = (textStyle ?: MaterialTheme.typography.bodyLarge).copy(color = if (enabled) t.ink else t.ink3),
            decorationBox = { inner ->
                FieldBox(bw, bc, leadingIcon, trailing, singleLine) {
                    if (value.isEmpty() && placeholder != null) Text(placeholder, style = textStyle ?: MaterialTheme.typography.bodyLarge, color = t.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
    }
}

/** Soft filled text field (TextFieldValue). */
@Composable
fun AppTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    supportingText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    enabled: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    autoFocus: Boolean = false,
    textStyle: TextStyle? = null,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focus = remember { FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val (bw, bc) = fieldBorder(focused, isError)
    FieldFrame(focused, isError, enabled, label, supportingText, modifier) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            enabled = enabled,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            interactionSource = interaction,
            cursorBrush = SolidColor(t.accent),
            textStyle = (textStyle ?: MaterialTheme.typography.bodyLarge).copy(color = if (enabled) t.ink else t.ink3),
            decorationBox = { inner ->
                FieldBox(bw, bc, leadingIcon, trailing, singleLine) {
                    if (value.text.isEmpty() && placeholder != null) Text(placeholder, style = textStyle ?: MaterialTheme.typography.bodyLarge, color = t.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
    }
}

@Composable
private fun FieldBox(borderWidth: Dp, borderColor: Color, leadingIcon: ImageVector?, trailing: (@Composable () -> Unit)?, singleLine: Boolean, content: @Composable () -> Unit) {
    val t = NotePadTheme.tokens
    val shape = RoundedCornerShape(Radius.field)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .background(t.surface2, shape)
            .border(borderWidth, borderColor, shape)
            .padding(start = if (leadingIcon != null) 12.dp else 16.dp, end = if (trailing != null) 6.dp else 16.dp, top = if (singleLine) 0.dp else 13.dp, bottom = if (singleLine) 0.dp else 13.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, null, tint = t.ink3, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { content() }
        if (trailing != null) trailing()
    }
}

/** Editable pill search field (48 dp). Shows a clear button once there is a query. */
@Composable
fun AppSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search",
    onSearch: (() -> Unit)? = null,
    autoFocus: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    elevated: Boolean = false,
) {
    val t = NotePadTheme.tokens
    val focus = remember { FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val shape = RoundedCornerShape(Radius.field)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        modifier = modifier.focusRequester(focus),
        cursorBrush = SolidColor(t.accent),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = t.ink),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .then(if (elevated) Modifier.softShadow(shape, 6.dp) else Modifier)
                    .background(if (elevated) t.surface else t.surface2, shape)
                    .then(if (elevated) Modifier.border(1.dp, t.border, shape) else Modifier)
                    .padding(start = if (leading != null) 4.dp else 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leading != null) leading() else {
                    Icon(AppIcons.Search, null, tint = t.ink3, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = t.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
                AnimatedVisibility(query.isNotEmpty(), enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f)) {
                    AppIconButton(AppIcons.Close, "Clear search", onClick = { onQueryChange("") }, size = 40.dp, glyphSize = 18.dp, tint = t.ink2)
                }
                if (trailing != null) trailing() else if (query.isEmpty()) Spacer(Modifier.width(12.dp))
            }
        },
    )
}

/** Non-editable search trigger with the same look as [AppSearchField]. */
@Composable
fun SearchPill(placeholder: String, onClick: () -> Unit, modifier: Modifier = Modifier, elevated: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.field)
    Row(
        modifier
            .height(48.dp)
            .then(if (elevated) Modifier.softShadow(shape, 6.dp) else Modifier)
            .clip(shape)
            .background(if (elevated) t.surface else t.surface2)
            .then(if (elevated) Modifier.border(1.dp, t.border, shape) else Modifier)
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .pressable(interaction, pressedScale = 0.985f)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Search, null, tint = t.ink3, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = t.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (trailing != null) trailing() else Spacer(Modifier.width(10.dp))
    }
}

/** Compact track inside a 52 x 48 dp target; the whole target is toggleable. */
@Composable
fun AppSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val t = NotePadTheme.tokens
    val track by animateColorAsState(if (checked) t.accent else t.surface3, tween(Motion.medium), label = "switchTrack")
    val offset by animateDpAsState(if (checked) 20.dp else 2.dp, Motion.snappy(), label = "switchThumb")
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier.size(width = 52.dp, height = 48.dp).then(
            if (onCheckedChange != null) Modifier.toggleable(
                checked, interaction, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange,
            ) else Modifier,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(width = 46.dp, height = 28.dp).clip(CircleShape)
                .background(if (enabled) track else track.copy(alpha = 0.4f)),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier.offset(x = offset).size(24.dp).softShadow(CircleShape, 1.dp)
                    .background(if (t.isDark && !checked) t.ink2 else Color.White, CircleShape),
            )
        }
    }
}

/** Slider with an ink track and a round paper thumb. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    enabled: Boolean = true,
    activeColor: Color? = null,
) {
    val t = NotePadTheme.tokens
    val colors = SliderDefaults.colors(
        thumbColor = t.surface,
        activeTrackColor = activeColor ?: t.ink,
        inactiveTrackColor = t.surface3,
        activeTickColor = Color.Transparent,
        inactiveTickColor = Color.Transparent,
        disabledActiveTrackColor = t.ink3,
        disabledInactiveTrackColor = t.surface2,
    )
    val interaction = remember { MutableInteractionSource() }
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.heightIn(min = 40.dp),
        valueRange = valueRange,
        steps = steps,
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        colors = colors,
        interactionSource = interaction,
        thumb = {
            Box(
                Modifier
                    .size(24.dp)
                    .softShadow(CircleShape, 3.dp)
                    .background(t.surface, CircleShape)
                    .border(1.dp, t.borderStrong, CircleShape),
            )
        },
        track = { state ->
            SliderDefaults.Track(
                sliderState = state,
                modifier = Modifier.height(5.dp),
                enabled = enabled,
                colors = colors,
                drawStopIndicator = null,
                thumbTrackGapSize = 0.dp,
            )
        },
    )
}

/**
 * Segmented control: muted track with a raised paper capsule that slides to the selection.
 * [icons] (optional, same size as [options]) adds a glyph before each label.
 */
@Composable
fun AppSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    icons: List<ImageVector?>? = null,
    height: Dp = 40.dp,
    iconOnly: Boolean = false,
) {
    val t = NotePadTheme.tokens
    val shape = RoundedCornerShape(11.dp)
    BoxWithConstraints(modifier.height(height).background(t.surface2, shape).padding(3.dp)) {
        val count = options.size.coerceAtLeast(1)
        val segment = maxWidth / count
        val x by animateDpAsState(segment * selectedIndex.coerceIn(0, count - 1), Motion.snappy(), label = "segment")
        Box(
            Modifier
                .offset(x = x)
                .width(segment)
                .fillMaxHeight()
                .softShadow(shape, 1.dp)
                .background(t.surface, shape),
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val fg by animateColorAsState(if (selected) t.accentInk else t.ink2, tween(Motion.short), label = "segFg")
                Row(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(shape)
                        .selectable(selected, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onSelect(index) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val icon = icons?.getOrNull(index)
                    if (icon != null) {
                        Icon(icon, if (iconOnly) label else null, tint = fg, modifier = Modifier.size(17.dp))
                        if (!iconOnly) Spacer(Modifier.width(6.dp))
                    }
                    if (!iconOnly || icon == null) Text(
                        label,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                        color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Compact checkbox with a full touch target when it handles taps itself. */
@Composable
fun AppCheckbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val t = NotePadTheme.tokens
    val fill by animateColorAsState(if (checked) t.accent else Color.Transparent, tween(Motion.short), label = "check")
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier.size(if (onCheckedChange != null) 48.dp else 22.dp).then(
            if (onCheckedChange != null) Modifier.toggleable(
                checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange,
            ) else Modifier,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(22.dp).clip(shape).background(fill)
                .border(1.5.dp, if (checked) t.accent else t.borderStrong, shape),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(checked, enter = scaleIn(initialScale = 0.85f) + fadeIn(), exit = fadeOut()) {
                Icon(AppIcons.Check, null, tint = t.onAccent, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/** Radio indicator with a full touch target when it handles taps itself. */
@Composable
fun AppRadio(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val t = NotePadTheme.tokens
    val dot by animateDpAsState(if (selected) 10.dp else 0.dp, Motion.snappy(), label = "radio")
    Box(
        modifier.size(if (onClick != null) 48.dp else 22.dp).then(
            if (onClick != null) Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            else Modifier,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .border(1.5.dp, if (selected) t.accent else t.borderStrong, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(dot).background(t.accent, CircleShape)) }
    }
}
