package com.hashim.notepad.ui.shots

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Production app navigation plus real SQLite; no fake native-picker success assertion. */
abstract class LibraryModalRegressionBase : RealAppShotsBase() {
    protected abstract val usesDrawer: Boolean
    private fun ComposeContentTestRule.modalNodes(text: String) =
        onAllNodes(hasText(text) and hasAnyAncestor(isDialog()), useUnmergedTree = true)
    private fun ComposeContentTestRule.awaitModal(text: String, exists: Boolean) {
        waitUntil(20_000) { modalNodes(text).fetchSemanticsNodes().isNotEmpty() == exists }
    }
    private fun ComposeContentTestRule.assertModalsAbsent() {
        listOf("Add to library", "New subject", "New notebook", "Blank notebook").forEach {
            assertTrue("Unexpected modal: $it", modalNodes(it).fetchSemanticsNodes().isEmpty())
        }
    }
    private fun ComposeContentTestRule.drawerAction(text: String) {
        if (usesDrawer) {
            tapDesc("Open navigation")
            waitUntil(20_000) {
                runCatching { onAllNodes(hasText(text) and hasClickAction()).onFirst().assertIsDisplayed() }.isSuccess
            }
        }
        onAllNodes(hasText(text) and hasClickAction()).onFirst().performClick()
        settle()
    }
    private fun ComposeContentTestRule.openAdd() {
        drawerAction("New notebook"); awaitModal("Add to library", true)
    }
    private fun ComposeContentTestRule.navigateSearch() {
        drawerAction("Search")
        waitUntil(20_000) { onAllNodesWithText("Search everything").fetchSemanticsNodes().isNotEmpty() }
    }
    private fun ComposeContentTestRule.navigateLibrary() {
        if (usesDrawer && onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isNotEmpty()) {
            tapDesc("Back")
        } else drawerAction("Library")
        waitUntil(20_000) { onAllNodesWithContentDescription("More for Cell Biology").fetchSemanticsNodes().isNotEmpty() }
        settle()
    }
    @Test fun dismissingAddThenCancelingNewSubjectDoesNotReopenEitherModalAcrossNavigation() = with(rule) {
        app(); openAdd(); tapDesc("Close Add to library"); awaitModal("Add to library", false)
        assertModalsAbsent()
        drawerAction("New subject"); awaitModal("New subject", true)
        modalNodes("Cancel").onFirst().performClick(); settle(); awaitModal("New subject", false)
        assertModalsAbsent()
        navigateSearch(); assertModalsAbsent()
        navigateLibrary(); assertModalsAbsent()
        navigateSearch(); navigateLibrary(); assertModalsAbsent()
    }
    @Test fun cancelingBlankNotebookDoesNotRevealAddToLibrary() = with(rule) {
        app(); openAdd(); modalNodes("Blank notebook").onFirst().performClick(); settle()
        awaitModal("New notebook", true); awaitModal("Add to library", false)
        modalNodes("Cancel").onFirst().performClick(); settle(); awaitModal("New notebook", false)
        assertModalsAbsent()
    }
    @Test fun repeatedlyReturningToLibraryKeepsAllLibraryModalsClosed() = with(rule) {
        app()
        repeat(4) { navigateLibrary(); assertModalsAbsent() }
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class LibraryModalRegressionPhoneShots : LibraryModalRegressionBase() { override val usesDrawer = true }

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = android.app.Application::class)
class LibraryModalRegressionTabletShots : LibraryModalRegressionBase() { override val usesDrawer = false }
