package com.hashim.notepad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Paper used by library grid/list previews. Notebook-specific cover colours remain available to
 * actual documents, but library previews use one readable surface in every workspace theme.
 */
internal fun libraryPreviewPaperFor(mode: ThemeMode): Color =
    if (mode == ThemeMode.SEPIA) PaperTokens.page else Color.White

@Composable
internal fun libraryPreviewPaper(): Color = libraryPreviewPaperFor(LocalThemeMode.current)
