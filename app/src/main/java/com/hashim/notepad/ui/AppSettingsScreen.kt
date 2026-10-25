package com.hashim.notepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hashim.notepad.ui.icons.AppIcons

/**
 * Native app-level settings. Document and drawing preferences stay with the editor; account,
 * encryption and cloud-audio actions stay nested in [AccountScreen] behind [onAccount].
 */
@Composable
fun AppSettingsScreen(
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    onThemeChange: (ThemeMode) -> Unit,
    onDynamicChange: (Boolean) -> Unit,
    onAccount: () -> Unit,
    onBack: () -> Unit,
    showBack: Boolean = true,
) {
    val windowClass = currentWindowClass()
    val phoneWindow = isPhoneWindow(LocalConfiguration.current.screenWidthDp)
    val t = NotePadTheme.tokens

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(t.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(horizontal = if (phoneWindow) 16.dp else windowClass.gutter, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            SettingsHeader(onBack = onBack, showBack = showBack)

            SettingsGroup(title = "Appearance") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    AppearanceOptions(
                        selected = themeMode,
                        onSelect = onThemeChange,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                GroupDivider(inset = 16.dp)
                SettingsRow(
                    title = "Use wallpaper colours",
                    subtitle = "Use your device palette for accents",
                    icon = AppIcons.Palette,
                    trailing = {
                        AppSwitch(
                            checked = dynamicColor,
                            onCheckedChange = onDynamicChange,
                        )
                    },
                )
            }

            SettingsGroup(title = "Sync") {
                SettingsRow(
                    title = "Sync & account",
                    subtitle = "Account, encryption, sync and cloud audio",
                    icon = AppIcons.Cloud,
                    onClick = onAccount,
                )
            }

            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SettingsHeader(onBack: () -> Unit, showBack: Boolean) {
    val t = NotePadTheme.tokens
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBack) {
            BackButton(onClick = onBack)
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.displaySmall.copy(fontFamily = titleFontFamily("Settings")),
                color = t.ink,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Shape how Inkloom looks and stays in step.",
                style = MaterialTheme.typography.bodyMedium,
                color = t.ink2,
            )
        }
    }
}
