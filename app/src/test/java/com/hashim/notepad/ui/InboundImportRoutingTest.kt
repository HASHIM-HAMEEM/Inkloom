package com.hashim.notepad.ui

import android.app.Application
import android.net.Uri
import com.hashim.notepad.InboundShare
import com.hashim.notepad.InboundShareEvent
import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class InboundImportRoutingTest {
    private val uri = Uri.parse("content://qa.files/protected.pdf")

    @Test fun viewUsesTheExistingSharedLibraryCoordinator() {
        val event = libraryInboundImport(null, uri, "view-1", null)!!
        assertEquals("view:view-1", event.id)
        assertEquals(listOf(uri), event.share.uris)
        assertNull(event.share.mimeType) // The real IO classifier, not filename trust, decides the kind.
        assertEquals("view-1", consumedViewEventId(event.id, uri, "view-1"))
    }

    @Test fun replayIsIgnoredButANewExplicitViewOfSameUriRemainsARequest() {
        assertNull(libraryInboundImport(null, uri, "view-1", "view-1"))
        assertNotNull(libraryInboundImport(null, uri, "view-2", "view-1"))
    }

    @Test fun shareAndViewNamespacesDoNotConsumeEachOther() {
        val shared = InboundShareEvent("share-1", InboundShare(listOf(uri), "application/pdf"))
        assertSame(shared, libraryInboundImport(shared, uri, "view-1", null))
        assertNull(consumedViewEventId(shared.id, uri, "view-1"))
    }

    @Test fun committedFilesAreNotOfferedAgainAndPasswordPendingKeepsLaterFiles() {
        val later = Uri.parse("content://qa.files/later.pdf")
        val already = Uri.parse("content://qa.files/already.pdf")
        val afterFirst = remainingImportUris(listOf(already, uri, later), listOf(already))
        assertEquals(listOf(uri, later), afterFirst)
        assertEquals(listOf(later), remainingImportUris(afterFirst, listOf(uri)))
    }

    @Test fun savedPendingRequestContainsOnlyUriStringsNotPasswordState() {
        val scope = object : SaverScope { override fun canBeSaved(value: Any) = true }
        val saved = with(pendingImportUriSaver) { scope.save(listOf(uri)) }!!
        assertEquals(listOf(uri.toString()), saved)
        assertEquals(listOf(uri), pendingImportUriSaver.restore(saved))
    }
}
