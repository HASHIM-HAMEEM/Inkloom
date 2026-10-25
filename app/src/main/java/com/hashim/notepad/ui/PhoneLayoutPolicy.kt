package com.hashim.notepad.ui

/**
 * Phone-specific layout decisions. Keep this breakpoint tied to the current window width, not the
 * physical device: a 600..839dp drawer-backed window is medium and must not inherit phone-only
 * stacking or inset assumptions.
 */
internal const val PHONE_WINDOW_MAX_WIDTH_DP = 600

internal fun isPhoneWindow(widthDp: Int): Boolean = widthDp < PHONE_WINDOW_MAX_WIDTH_DP

/** Compact actions remain reachable when width or user font scale leaves no safe horizontal row. */
internal fun stackPhoneActions(widthDp: Int, fontScale: Float): Boolean =
    isPhoneWindow(widthDp) && (widthDp <= 360 || fontScale >= 1.3f)

/** Keep the editor field useful above the IME on compact windows without changing tablet density. */
internal fun phoneTextEditorMaxLines(widthDp: Int, fontScale: Float): Int =
    if (stackPhoneActions(widthDp, fontScale)) 6 else 8
