package com.hashim.notepad.pdf

/**
 * Clipboard policy for PDF selections. Selection text is already the app's geometry-ordered
 * Unicode string; copying must not trim, normalize, or otherwise rewrite it.
 */
internal object PdfSelectionCopyPolicy {
    /** Empty selections are not actionable, but every non-empty code unit is preserved verbatim. */
    fun copyableText(text: String): String? = text.takeIf { it.isNotEmpty() }

    /** Android 13+ surfaces clipboard feedback itself; older releases need app feedback. */
    fun shouldShowAppFeedback(sdkInt: Int): Boolean = sdkInt < 33

    fun pageSelectionFeedback(hasText: Boolean): String =
        if (hasText) "Page text selected" else "No selectable text on this page"
}
