package com.hashim.notepad.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryPaperPolicyTest {
    @Test
    fun defaultWorkspaceModesUseWhiteLibraryPreviewPaper() {
        assertEquals(Color.White, libraryPreviewPaperFor(ThemeMode.LIGHT))
        assertEquals(Color.White, libraryPreviewPaperFor(ThemeMode.DARK))
        assertEquals(Color.White, libraryPreviewPaperFor(ThemeMode.SYSTEM))
    }

    @Test
    fun sepiaLibraryPreviewUsesPaperTokenPage() {
        assertEquals(PaperTokens.page, libraryPreviewPaperFor(ThemeMode.SEPIA))
    }
}
