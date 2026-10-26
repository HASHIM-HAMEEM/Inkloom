package com.hashim.notepad.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hashim.notepad.sync.HttpException
import com.hashim.notepad.sync.SyncManager
import com.hashim.notepad.sync.SyncConflictSummary
import com.hashim.notepad.sync.SyncState
import com.hashim.notepad.ui.icons.AppIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Visual description of one sync state: icon, tone and short label. */
private data class SyncLook(val icon: ImageVector, val tone: Tone, val label: String)

/** Sign-in, end-to-end encryption passphrase and sync status. Everything else in the app works without it. */
@Composable
fun AccountScreen(onBack: () -> Unit, showBack: Boolean = true) {
    val context = LocalContext.current
    val t = NotePadTheme.tokens
    val sync = remember { SyncManager.get(context) }
    val status by sync.status.collectAsState()
    val conflicts by sync.conflicts.collectAsState()
    val passphraseOnServer by sync.passphraseOnServer.collectAsState()
    val session by sync.auth.session.collectAsState()
    val storageError by sync.auth.storageError.collectAsState()
    val audioCleanupEnabled by sync.audioCleanupEnabled.collectAsState()
    var cleanupPrompt by remember { mutableStateOf<String?>(null) }
    var switchAccountPrompt by remember { mutableStateOf(false) }
    var selectedConflict by remember { mutableStateOf<SyncConflictSummary?>(null) }
    LaunchedEffect(status.state, session?.userId) {
        if (status.state == SyncState.NEEDS_KEY) sync.checkPassphraseOnServer()
    }
    LaunchedEffect(session?.userId, status.lastSyncAt) {
        if (session != null) sync.refreshConflicts()
    }
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(sync.auth.pendingConfirmationEmail.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var confirmationEmail by remember { mutableStateOf(sync.auth.pendingConfirmationEmail.orEmpty()) }
    var addingAccount by rememberSaveable { mutableStateOf(false) }
    val accountState = if (session == null && status.state != SyncState.DISABLED) SyncState.SIGNED_OUT else status.state

    LaunchedEffect(session?.userId) {
        if (session != null) {
            password = ""
            confirmationEmail = ""
            addingAccount = false
        }
    }

    fun run(block: suspend () -> String?) {
        if (busy) return
        busy = true; error = null; info = null
        scope.launch {
            try {
                info = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = friendlyAuthError(e)
            } finally {
                busy = false
            }
        }
    }

    val look = when (accountState) {
        SyncState.DISABLED -> SyncLook(AppIcons.CloudOff, Tone.Neutral, "Sync off")
        SyncState.SIGNED_OUT -> SyncLook(AppIcons.Smartphone, Tone.Neutral, "On this device only")
        SyncState.NEEDS_KEY -> SyncLook(AppIcons.Key, Tone.Warning, "Passphrase needed")
        SyncState.IDLE -> if (status.lastSyncAt > 0 && status.pending == 0) SyncLook(AppIcons.CloudCheck, Tone.Success, "Up to date") else SyncLook(AppIcons.CloudUpload, Tone.Accent, "Ready to sync")
        SyncState.SYNCING -> SyncLook(AppIcons.Refresh, Tone.Accent, "Syncing")
        SyncState.ERROR -> SyncLook(AppIcons.CircleAlert, Tone.Danger, "Sync error")
        SyncState.OFFLINE -> SyncLook(AppIcons.WifiOff, Tone.Warning, "Offline")
    }
    val headline = when (accountState) {
        SyncState.DISABLED -> "Sync is not configured in this build"
        SyncState.SIGNED_OUT -> "Your notes stay on this device"
        SyncState.NEEDS_KEY -> when (passphraseOnServer) {
            true -> "Enter the passphrase you chose on your other device"
            false -> "Choose an encryption passphrase to start syncing"
            null -> "Checking your account…"
        }
        SyncState.IDLE -> "Connected"
        SyncState.SYNCING -> "Syncing your notes…"
        SyncState.ERROR -> "Sync stopped"
        SyncState.OFFLINE -> "Offline — changes are queued"
    }

    Box(Modifier.fillMaxSize().background(t.bg), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = if (showBack) 16.dp else 28.dp).padding(bottom = 40.dp)
                    .animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (showBack) Row(Modifier.height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton(onBack)
                } else Spacer(Modifier.height(32.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Sync", style = MaterialTheme.typography.displaySmall, color = t.ink, modifier = Modifier.semantics { heading() })
                    Text(
                        "No account is needed to use NotePad. Add one only to keep notes in step across your phone and tablet.",
                        style = MaterialTheme.typography.bodyMedium, color = t.ink2,
                    )
                }

                StatusCard(look, headline, session?.email, status.lastSyncAt, if (session != null) status.pending else 0, status.message, accountState == SyncState.ERROR, showPending = session != null)

                if (session != null && conflicts.isNotEmpty()) {
                    InlineBanner(
                        text = "A version from this device and a cloud version are both retained. Review the item before syncing again; nothing is silently discarded.",
                        title = "${conflicts.size} sync conflict${if (conflicts.size == 1) "" else "s"} need review",
                        tone = Tone.Warning,
                        icon = AppIcons.CircleAlert,
                    )
                    SettingsGroup(title = "Retained versions") {
                        conflicts.forEachIndexed { index, conflict ->
                            if (index > 0) GroupDivider()
                            SettingsRow(
                                "${conflict.tableName} · ${conflict.rowId}",
                                subtitle = "Cloud version ${conflict.remoteVersion}; ${conflict.originalDevice} and cloud candidates retained",
                                icon = AppIcons.History,
                                enabled = !busy,
                                onClick = { selectedConflict = conflict },
                            )
                        }
                    }
                }

                if (storageError != null && session == null) InlineBanner(
                    text = storageError!!,
                    title = "Secure storage unavailable",
                    tone = Tone.Warning,
                    icon = AppIcons.Lock,
                    actionLabel = "Retry secure storage",
                    onAction = { run {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { sync.auth.reload() }
                        null
                    } },
                )

                when (accountState) {
                    SyncState.DISABLED -> InlineBanner(
                        "You can keep creating, editing and exporting notes without an account.",
                        icon = AppIcons.Info,
                    )
                    SyncState.SIGNED_OUT -> {
                        if (!addingAccount && confirmationEmail.isBlank()) {
                            SettingsGroup {
                                BenefitRow(AppIcons.Lock, "End-to-end encrypted", "Notes are encrypted on this device with a passphrase only you know")
                                GroupDivider()
                                BenefitRow(AppIcons.Tablet, "Phone and tablet", "The same notebooks, pages and PDFs everywhere")
                                GroupDivider()
                                BenefitRow(AppIcons.WifiOff, "Offline first", "Write anywhere; changes sync when you are back online")
                            }
                            AppButton("Add sync account", onClick = { addingAccount = true }, modifier = Modifier.fillMaxWidth(), icon = AppIcons.LogIn, size = ButtonSize.Large)
                        } else {
                            SettingsGroup(title = "Account") {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    AppTextField(
                                        email, { email = it }, Modifier.fillMaxWidth(), label = "Email", leadingIcon = AppIcons.Mail,
                                        enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                    )
                                    AppTextField(
                                        password, { password = it }, Modifier.fillMaxWidth(), label = "Password", leadingIcon = AppIcons.Lock,
                                        enabled = !busy, supportingText = "At least 6 characters",
                                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                        trailing = {
                                            AppIconButton(
                                                if (passwordVisible) AppIcons.EyeOff else AppIcons.Eye,
                                                if (passwordVisible) "Hide password" else "Show password",
                                                onClick = { passwordVisible = !passwordVisible }, size = 36.dp, glyphSize = 18.dp, tint = t.ink3,
                                            )
                                        },
                                    )
                                }
                            }
                            AppButton(
                                "Connect existing account",
                                onClick = { run { sync.signIn(email, password); null } },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy && email.isNotBlank() && password.isNotBlank(),
                                loading = busy,
                            )
                            AppButton(
                                "Create account",
                                onClick = {
                                    run {
                                        val result = sync.signUp(email, password)
                                        if (result != null) confirmationEmail = sync.auth.pendingConfirmationEmail.orEmpty()
                                        result
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                kind = ButtonKind.Outlined,
                                enabled = !busy && email.isNotBlank() && password.length >= 6,
                            )
                            if (confirmationEmail.isBlank()) AppTextButton("Not now", onClick = { addingAccount = false }, modifier = Modifier.align(Alignment.CenterHorizontally))
                        }
                        if (confirmationEmail.isNotBlank()) InlineBanner(
                            "Check your email and tap the link — it opens NotePad.",
                            tone = Tone.Accent, icon = AppIcons.Mail, title = "Confirm $confirmationEmail",
                            actionLabel = if (busy) null else "Resend",
                            onAction = {
                                val address = confirmationEmail
                                run { sync.resendSignUpConfirmation(address); "Confirmation email sent" }
                            },
                        )
                    }
                    SyncState.NEEDS_KEY -> {
                        InlineBanner(
                            if (passphraseOnServer == true) {
                                "This account's notes are encrypted with a passphrase you set on another device. It is not your account password and NotePad cannot recover it — if you have forgotten it, disconnect and reset sync from that device."
                            } else {
                                "The passphrase encrypts your notes before they leave the device. It is never sent to the server and cannot be recovered — write it down and use the same one on every device."
                            },
                            tone = Tone.Warning, icon = AppIcons.Shield,
                        )
                        AppTextField(
                            passphrase, { passphrase = it }, Modifier.fillMaxWidth(),
                            label = if (passphraseOnServer == true) "Your existing passphrase" else "New encryption passphrase",
                            supportingText = "8 or more characters", leadingIcon = AppIcons.Key,
                            visualTransformation = PasswordVisualTransformation(),
                        )
                        AppButton(
                            "Unlock sync",
                            onClick = { run { sync.setPassphrase(passphrase); passphrase = ""; "Encryption enabled" } },
                            modifier = Modifier.fillMaxWidth(), icon = AppIcons.Unlock,
                            enabled = !busy && passphrase.length >= 8, loading = busy,
                        )
                        AppTextButton("Disconnect account", onClick = { run { sync.signOut(); null } }, enabled = !busy, color = t.danger, modifier = Modifier.align(Alignment.CenterHorizontally))
                    }
                    else -> SettingsGroup {
                        SettingsRow(
                            "Switch sync account",
                            subtitle = "Your local notes will be queued for the new account only after you confirm.",
                            icon = AppIcons.User,
                            enabled = !busy,
                            onClick = { switchAccountPrompt = true },
                        )
                        GroupDivider()
                        SettingsRow(
                            "Sync now",
                            subtitle = if (status.pending > 0) "${status.pending} change${if (status.pending == 1) "" else "s"} waiting" else "Check for changes from other devices",
                            icon = AppIcons.Refresh,
                            enabled = !busy && status.state != SyncState.SYNCING,
                            onClick = { run { if (!sync.syncNow()) sync.requestSync(30_000); null } },
                            trailing = if (busy || status.state == SyncState.SYNCING) ({ AppSpinner(size = 18.dp) }) else null,
                        )
                        GroupDivider()
                        SettingsRow(
                            "Disconnect account",
                            subtitle = "Notes stay on this device",
                            icon = AppIcons.LogOut,
                            destructive = true,
                            enabled = !busy,
                            onClick = { run { sync.signOut(); null } },
                        )
                    }
                }

                if (session != null && sync.key() != null) {
                    SettingsGroup(title = "Cloud audio storage") {
                        SettingsRow(
                            "Clean unused deleted audio", subtitle = "Only after 7 days. Active, linked and shared recordings are protected.",
                            icon = AppIcons.Trash, enabled = !busy && status.state != SyncState.SYNCING,
                            onClick = { cleanupPrompt = "manual" },
                        )
                        GroupDivider()
                        SettingsRow(
                            "Automatic cleanup", subtitle = "After successful sync. Local files are kept for backup.",
                            trailing = {
                                AppSwitch(checked = audioCleanupEnabled, onCheckedChange = { enabled ->
                                    if (enabled) cleanupPrompt = "automatic" else sync.setAudioCleanupEnabled(false)
                                }, enabled = !busy)
                            },
                        )
                    }
                }
                if (cleanupPrompt != null) AppAlertDialog(
                    onDismissRequest = { cleanupPrompt = null },
                    title = { Text(if (cleanupPrompt == "automatic") "Enable audio cleanup?" else "Clean cloud audio?") },
                    text = { Text("Unused recordings deleted more than 7 days ago may be permanently removed from cloud storage. Active, incomplete, linked and shared audio is skipped. Local files and your backups are not deleted. Cloud removal cannot be undone without a retained local file or backup.") },
                    confirmButton = {
                        AppButton(if (cleanupPrompt == "automatic") "Enable" else "Clean cloud storage", onClick = {
                            val automatic = cleanupPrompt == "automatic"
                            cleanupPrompt = null
                            run {
                                if (automatic) {
                                    sync.setAudioCleanupEnabled(true)
                                    "Automatic cleanup enabled after sync. Local recording files remain on this device."
                                } else {
                                    val result = sync.cleanupAudioStorage()
                                    if (!result.complete && result.removedObjects == 0) throw IllegalStateException(result.message ?: "No objects could be safely removed")
                                    "Removed ${result.removedObjects} old cloud audio segments. Local files kept." + (result.message?.let { " $it" } ?: "")
                                }
                            }
                        })
                    },
                    dismissButton = { AppTextButton("Cancel", onClick = { cleanupPrompt = null }) },
                )
                if (switchAccountPrompt) AppAlertDialog(
                    onDismissRequest = { if (!busy) switchAccountPrompt = false },
                    title = { Text("Switch sync account?") },
                    text = {
                        Text("This disconnects the current credentials and encryption key. Notes already on this device stay here; after you connect another account, you explicitly authorize this local library to be delivered to that account. Nothing is deleted or silently merged.")
                    },
                    confirmButton = {
                        AppButton("Continue", onClick = {
                            switchAccountPrompt = false
                            run {
                                sync.signOut()
                                addingAccount = true
                                "Current account disconnected. Enter the next account to continue."
                            }
                        }, enabled = !busy)
                    },
                    dismissButton = { AppTextButton("Cancel", onClick = { switchAccountPrompt = false }, enabled = !busy) },
                )
                selectedConflict?.let { conflict ->
                    AppAlertDialog(
                        onDismissRequest = { if (!busy) selectedConflict = null },
                        title = { Text("Review retained versions") },
                        text = {
                            Text("${conflict.tableName} · ${conflict.rowId}\nCloud version ${conflict.remoteVersion} is retained alongside this device's encrypted candidate. Choose a version only if this account and passphrase are still active.")
                        },
                        confirmButton = {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AppButton("Keep this device", onClick = {
                                    run {
                                        val message = sync.keepLocalConflict(conflict)
                                        selectedConflict = null
                                        message
                                    }
                                }, enabled = !busy)
                                AppButton("Use this cloud version", onClick = {
                                    run {
                                        val message = sync.useCloudConflict(conflict)
                                        selectedConflict = null
                                        message
                                    }
                                }, enabled = !busy, kind = ButtonKind.Outlined)
                            }
                        },
                        dismissButton = { AppTextButton("Cancel", onClick = { selectedConflict = null }, enabled = !busy) },
                    )
                }

                AnimatedVisibility(error != null, enter = fadeIn(), exit = fadeOut()) {
                    InlineBanner(error.orEmpty(), tone = Tone.Danger, icon = AppIcons.CircleAlert)
                }
                AnimatedVisibility(info != null, enter = fadeIn(), exit = fadeOut()) {
                    InlineBanner(info.orEmpty(), tone = Tone.Success, icon = AppIcons.CircleCheck)
                }
            }
        }
    }
}

@Composable
private fun StatusCard(look: SyncLook, headline: String, email: String?, lastSyncAt: Long, pending: Int, message: String?, isError: Boolean, showPending: Boolean) {
    val t = NotePadTheme.tokens
    val (soft, fg) = toneColors(look.tone)
    val shape = RoundedCornerShape(Radius.xl)
    Column(Modifier.fillMaxWidth().background(t.surface, shape).border(Spec.hairline, t.border, shape).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(soft, RoundedCornerShape(Radius.md)), contentAlignment = Alignment.Center) {
                Icon(look.icon, null, tint = fg, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(fg, CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text(look.label, style = MaterialTheme.typography.labelMedium, color = fg)
                }
                Spacer(Modifier.height(2.dp))
                Text(headline, style = MaterialTheme.typography.titleMedium, color = t.ink)
            }
        }
        if (email != null || lastSyncAt > 0 || (showPending && pending > 0) || message != null) {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().height(Spec.hairline).background(t.border))
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                email?.let { MetaLine(AppIcons.User, "Account", it) }
                if (lastSyncAt > 0) MetaLine(AppIcons.History, "Last sync", friendlyDate(lastSyncAt))
                if (showPending) MetaLine(AppIcons.CloudUpload, "Pending changes", if (pending == 0) "None" else "$pending")
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (isError) t.danger else t.ink3) }
            }
        }
    }
}

@Composable
private fun MetaLine(icon: ImageVector, label: String, value: String) {
    val t = NotePadTheme.tokens
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = t.ink3, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = t.ink2, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = t.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BenefitRow(icon: ImageVector, title: String, body: String) {
    SettingsRow(title, subtitle = body, icon = icon)
}

/** Turns Supabase auth/HTTP failures into a sentence that says what to do next. */
internal fun friendlyAuthError(e: Exception): String {
    val raw = e.message.orEmpty()
    val lower = raw.lowercase()
    return when {
        e is HttpException && ("invalid login credentials" in lower || "invalid_credentials" in lower || "invalid_grant" in lower) ->
            "Wrong email or password. If you have no account yet, use Create account."
        "email not confirmed" in lower || "email_not_confirmed" in lower ->
            "Confirm your email first — open the link we sent you, then connect again."
        "already registered" in lower || "already been registered" in lower || "user_already_exists" in lower ->
            "This email already has an account. Use Connect existing account instead."
        "password should be" in lower || "weak_password" in lower ->
            "Password is too short — use at least 6 characters."
        e is HttpException && e.code == 429 || "rate limit" in lower || "over_email_send_rate_limit" in lower ->
            "Too many attempts. Wait a minute and try again."
        e is HttpException && e.code >= 500 -> "The sync server is having trouble (HTTP ${e.code}). Try again in a few minutes."
        e is java.io.IOException && e !is HttpException -> "No connection. Check the network and try again."
        raw.isNotBlank() -> raw.removePrefix("HTTP ").let { if (it.firstOrNull()?.isDigit() == true) "Server replied: $it" else it }
        else -> "Could not complete this action. Please try again."
    }
}
