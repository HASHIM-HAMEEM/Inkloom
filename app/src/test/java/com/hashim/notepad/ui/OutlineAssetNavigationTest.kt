package com.hashim.notepad.ui

import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PageKind
import org.junit.Assert.*
import org.junit.Test

class OutlineAssetNavigationTest {
    @Test fun chapterIndexCannotJumpIntoAnotherAppendedPdf() {
        val first = Page("a0", "notebook", 0.0, PageKind.PDF, "asset-a", 0, 600f, 800f, 1, 1)
        val second = first.copy(id = "b0", sortKey = 1.0, assetId = "asset-b")
        val paper = first.copy(id = "paper", kind = PageKind.LINED, assetId = null, pdfPageIndex = null)
        val pages = listOf(first, paper, second)
        assertEquals(second, outlinePageTarget(pages, "asset-b", 0))
        assertEquals(first, outlinePageTarget(pages.reversed(), "asset-a", 0))
        assertNull(outlinePageTarget(pages, "asset-b", 1))
        assertNull(outlinePageTarget(pages, "missing", 0))
        assertNull(outlinePageTarget(pages, null, 0))
    }
}
