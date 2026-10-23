package com.hashim.notepad.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BookmarkSidebarPolicyTest {
    @Test
    fun readerBookmarkShortcutOpensMarksInsteadOfInheritedSearch() {
        assertEquals(
            PageSidebarOpenState(open = true, tab = PageSidebarTab.MARKS),
            sidebarOpenState(
                PageSidebarOpenState(open = false, tab = PageSidebarTab.SEARCH),
                PageSidebarTab.MARKS,
            ),
        )
    }

    @Test
    fun repeatedShortcutOnSameTabCollapsesButDifferentShortcutSwitchesTab() {
        val pagesOpen = PageSidebarOpenState(open = true, tab = PageSidebarTab.PAGES)
        assertEquals(
            PageSidebarOpenState(open = true, tab = PageSidebarTab.BOOKMARKS),
            sidebarOpenState(pagesOpen, PageSidebarTab.BOOKMARKS),
        )
        assertEquals(
            PageSidebarOpenState(open = false, tab = PageSidebarTab.BOOKMARKS),
            sidebarOpenState(
                PageSidebarOpenState(open = true, tab = PageSidebarTab.BOOKMARKS),
                PageSidebarTab.BOOKMARKS,
            ),
        )
    }

    @Test
    fun explicitTabIndicesMatchSidebarChipOrder() {
        assertEquals(0, PageSidebarTab.PAGES.index)
        assertEquals(2, PageSidebarTab.MARKS.index)
        assertEquals(3, PageSidebarTab.BOOKMARKS.index)
        assertEquals(4, PageSidebarTab.SEARCH.index)
    }
}
