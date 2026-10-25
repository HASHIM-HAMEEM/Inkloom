package com.hashim.notepad.ui.shots

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.NotePadRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

abstract class BookmarkInteractionBase : RealAppShotsBase() {
    @Test fun toolbarBookmarkOpensBookmarksNotTheDefaultPagesTabAndReopensCorrectly() = with(rule) {
        app(); tap("Cell Biology")
        tapDesc("Open bookmarked pages")
        waitUntil(20_000) { onAllNodesWithText("No bookmarks yet", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(onAllNodesWithText("Bookmarks", useUnmergedTree = false).fetchSemanticsNodes().any {
            it.config.getOrElse(SemanticsProperties.Selected) { false }
        })
        tapDesc("Close page sidebar")
        tapDesc("Open pages and contents")
        waitUntil(20_000) { onAllNodesWithText("Pages", useUnmergedTree = false).fetchSemanticsNodes().any {
            it.config.getOrElse(SemanticsProperties.Selected) { false }
        } }
        tapDesc("Close page sidebar")
        tapDesc("Open bookmarked pages")
        waitUntil(20_000) { onAllNodesWithText("No bookmarks yet", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aBookmarkedPageIsActuallyShownAndNavigable() = with(rule) {
        val repo = NotePadRepository.get(ApplicationProvider.getApplicationContext<Context>())
        runBlocking {
            val notebook = repo.notebooks().first().first { it.title == "Cell Biology" }
            repo.setPageBookmarked(repo.pages(notebook.id).first()[1].id, true)
        }
        app(); tap("Cell Biology"); tapDesc("Open bookmarked pages")
        waitUntil(20_000) { onAllNodesWithText("Page 2", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("Page 2", useUnmergedTree = true).onFirst().performClick()
        settle()
        waitUntil(20_000) {
            onAllNodesWithText("Page 2 of 3", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
                onAllNodes(hasContentDescription("Page 2 of 3", substring = true), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
        }
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class BookmarkPhoneInteractionShots : BookmarkInteractionBase()

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = android.app.Application::class)
class BookmarkTabletInteractionShots : BookmarkInteractionBase()
