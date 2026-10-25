package com.hashim.notepad.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp

/** The source used when a typed-text copy action writes to the system clipboard. */
enum class TypedTextCopyMode { SELECTION, ALL }

data class TypedTextCopyPayload(val text: String, val mode: TypedTextCopyMode)

/**
 * Returns the exact text requested by a typed-text Copy action.
 *
 * TextRange can be reversed when the user drags from right to left. A collapsed selection means
 * that there is no selected range, so the explicit action copies the complete field. No trimming,
 * normalization, or clipboard reads are performed here.
 */
fun typedTextCopyPayload(value: TextFieldValue): TypedTextCopyPayload {
    val selection = value.selection
    if (selection.collapsed) return TypedTextCopyPayload(value.text, TypedTextCopyMode.ALL)
    val start = minOf(selection.start, selection.end).coerceIn(0, value.text.length)
    val end = maxOf(selection.start, selection.end).coerceIn(start, value.text.length)
    return TypedTextCopyPayload(value.text.substring(start, end), TypedTextCopyMode.SELECTION)
}

/** Selects every UTF-16 code unit without changing text or composition state. */
fun typedTextSelectAll(value: TextFieldValue): TextFieldValue =
    value.copy(selection = TextRange(0, value.text.length))

/**
 * Reusable editor for typed note text. BasicTextField (through AppTextField) intentionally remains
 * the source of truth for native long-press word selection, handles, context menu, IME, cut/paste,
 * accessibility actions, and RTL behavior. The surrounding actions only update selection state or
 * the clipboard; they never rewrite the text.
 */
@Composable
fun NoteTextEditor(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    minLines: Int = 3,
    maxLines: Int = 12,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val clipboard = LocalClipboardManager.current
    var copyFeedback by remember { mutableStateOf<String?>(null) }
    val copyPayload = typedTextCopyPayload(value)
    val hasText = value.text.isNotEmpty()
    val hasSelection = !value.selection.collapsed
    val actionModifier = Modifier.focusProperties { canFocus = false }
    val configuration = LocalConfiguration.current
    val stackActions = stackPhoneActions(configuration.screenWidthDp, configuration.fontScale)

    // The dialog hosting this editor can be resized by the IME. Keep the explicit actions in the
    // same inset-aware subtree as the field rather than letting the keyboard cover them.
    Column(modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AppTextField(
            value = value,
            onValueChange = {
                copyFeedback = null
                onValueChange(it)
            },
            modifier = Modifier.fillMaxWidth(),
            label = label,
            placeholder = placeholder,
            singleLine = false,
            minLines = minLines,
            maxLines = maxLines,
            // ContentOrLtr keeps Latin text familiar while allowing Arabic/RTL content to lead.
            textStyle = textStyle.copy(textDirection = TextDirection.ContentOrLtr),
        )
        val selectAll: @Composable () -> Unit = {
            AppTextButton(
                text = "Select all",
                modifier = actionModifier,
                enabled = hasText,
                onClick = {
                    // copy() preserves the current composing region and text exactly.
                    copyFeedback = null
                    onValueChange(typedTextSelectAll(value))
                },
            )
        }
        val copy: @Composable () -> Unit = {
            AppTextButton(
                text = if (hasSelection) "Copy" else "Copy all",
                modifier = actionModifier,
                enabled = hasText,
                onClick = {
                    clipboard.setText(AnnotatedString(copyPayload.text))
                    // Android 13+ provides the system clipboard confirmation. Keep the inline
                    // live-region feedback only for older releases so users do not get two
                    // confirmations for one explicit copy action.
                    copyFeedback = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        if (copyPayload.mode == TypedTextCopyMode.SELECTION) {
                            "Copied selection"
                        } else {
                            "Copied all text"
                        }
                    } else {
                        null
                    }
                },
            )
        }
        if (stackActions) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = androidx.compose.ui.Alignment.End) {
                selectAll()
                copy()
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                selectAll()
                copy()
            }
        }
        copyFeedback?.let { feedback ->
            Text(
                feedback,
                style = MaterialTheme.typography.labelMedium,
                color = NotePadTheme.tokens.ink2,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
