package com.hashim.notepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hashim.notepad.ui.icons.AppIcons

/** Real appearance selectors, with a miniature of the workspace palette instead of abstract swatches. */
@Composable
internal fun AppearanceOptions(selected: ThemeMode, onSelect: (ThemeMode) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ThemeMode.entries.chunked(2).forEach { options ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                options.forEach { mode ->
                    ThemeOption(mode, mode == selected, { onSelect(mode) }, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ThemeOption(mode: ThemeMode, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val t = NotePadTheme.tokens
    val palette = when (mode) {
        ThemeMode.LIGHT -> LightTokens
        ThemeMode.DARK -> DarkTokens
        ThemeMode.SEPIA -> PaperTokens
        ThemeMode.SYSTEM -> if (isSystemInDarkTheme()) DarkTokens else LightTokens
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.clip(shape).background(t.surface2)
            .border(if (selected) 2.dp else 1.dp, if (selected) t.accent else t.border, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(7.dp)).background(palette.bg),
        ) {
            Column(
                Modifier.width(26.dp).fillMaxSize().background(palette.sidebar).padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.size(10.dp).background(palette.accent, RoundedCornerShape(3.dp)))
                Box(Modifier.fillMaxWidth().height(3.dp).background(palette.ink3.copy(alpha = 0.4f)))
                Box(Modifier.fillMaxWidth().height(3.dp).background(palette.ink3.copy(alpha = 0.4f)))
            }
            Column(Modifier.weight(1f).padding(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.width(36.dp).height(4.dp).background(palette.ink2, RoundedCornerShape(2.dp)))
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    repeat(2) {
                        Box(Modifier.weight(1f).fillMaxSize().background(palette.surface, RoundedCornerShape(3.dp))
                            .border(1.dp, palette.border, RoundedCornerShape(3.dp)))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(mode.label, style = MaterialTheme.typography.titleSmall, color = t.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (selected) Icon(AppIcons.Check, null, tint = t.accentInk, modifier = Modifier.size(18.dp))
        }
    }
}
