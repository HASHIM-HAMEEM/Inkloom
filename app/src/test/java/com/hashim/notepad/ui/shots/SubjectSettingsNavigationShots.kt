package com.hashim.notepad.ui.shots

import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.NotePadRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Production router, production touch handlers and seeded SQLite; no native device claims. */
abstract class SubjectSettingsNavigationBase : RealAppShotsBase() {
    protected abstract val usesDrawer: Boolean
    private val repo: NotePadRepository get() = NotePadRepository.get(ApplicationProvider.getApplicationContext<Context>())
    private fun ComposeContentTestRule.subject(name: String) = onNode(
        hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab),
    )
    private fun ComposeContentTestRule.modal(text: String) = onAllNodes(
        hasText(text) and hasAnyAncestor(isDialog()), useUnmergedTree = true,
    ).onFirst()
    private fun ComposeContentTestRule.awaitText(text: String) {
        waitUntil(20_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        settle()
    }
    private fun ComposeContentTestRule.subjectActions(name: String) {
        // Virtual frame settling does not guarantee that the SQLite/Flow subject load has arrived.
        waitUntil(20_000) {
            onAllNodes(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                .fetchSemanticsNodes().size == 1
        }
        subject(name).performTouchInput { longClick() }
        awaitText("Subject actions")
    }
    private fun ComposeContentTestRule.openSettings() {
        if (usesDrawer) tapDesc("Open navigation")
        onAllNodes(hasText("Settings") and hasClickAction()).onFirst().performClick()
        awaitText("Sync & account")
    }

    @Test fun emptySubjectDeletionAlwaysHasConfirmationAndCancelPreservesIt() = with(rule) {
        val id = runBlocking { repo.createFolder("Empty subject") }
        app()
        subjectActions("Empty subject")
        modal("Delete").performClick()
        awaitText("This subject is empty.")
        capture(if (usesDrawer) "Subject_empty_phone_confirmation" else "Subject_empty_tablet_confirmation")
        assertTrue(runBlocking { repo.folders().first().any { it.id == id } })
        modal("Cancel").performClick(); settle()
        assertTrue(runBlocking { repo.folders().first().any { it.id == id } })
        subjectActions("Empty subject")
        modal("Delete").performClick(); awaitText("This subject is empty.")
        modal("Delete").performClick()
        waitUntil(20_000) { runBlocking { repo.folders().first().none { it.id == id } } }
        settle()
        assertFalse(runBlocking { repo.folders().first().any { it.id == id } })
    }

    @Test fun populatedSubjectDeletionPreservesBooksAndReturnsToAll() = with(rule) {
        val id = runBlocking { repo.folders().first().first { it.name == "Science" }.id }
        val before = runBlocking { repo.notebooks().first().filter { it.folderId == id } }
        val pageIds = runBlocking { before.flatMap { repo.pages(it.id).first().map { page -> page.id } } }
        app()
        waitUntil(20_000) { runCatching { subject("Science").fetchSemanticsNode() }.isSuccess }
        subject("Science").performClick(); settle()
        tapDesc("Manage subject Science")
        awaitText("Subject actions")
        modal("Delete").performClick(); awaitText("2 notebooks")
        onAllNodesWithText("preserved in All (No subject)", substring = true).onFirst().assertIsDisplayed()
        capture(if (usesDrawer) "Subject_populated_phone_confirmation" else "Subject_populated_tablet_confirmation")
        modal("Delete").performClick()
        waitUntil(20_000) { runBlocking { repo.folders().first().none { it.id == id } } }
        settle()
        val after = runBlocking { repo.notebooks().first() }
        before.forEach { book -> assertNull(after.first { it.id == book.id }.folderId) }
        assertEquals(pageIds, runBlocking { before.flatMap { repo.pages(it.id).first().map { page -> page.id } } })
        onNodeWithContentDescription("More for Cell Biology").assertIsDisplayed()
        onNodeWithText("All").assertIsSelected()
        Unit
    }

    @Test fun settingsOwnsAppearanceAndSyncAndAccountBackReturnsToSettings() = with(rule) {
        app(); openSettings()
        onNodeWithText("Appearance").assertIsDisplayed()
        onNodeWithText("Sync & account").performScrollTo().assertIsDisplayed().performClick()
        awaitText("Sync")
        tapDesc("Back")
        awaitText("Sync & account")
        if (usesDrawer) tapDesc("Back") else {
            onAllNodes(hasText("Library") and hasClickAction()).onFirst().performClick(); settle()
        }
        onNodeWithContentDescription("More for Cell Biology").assertIsDisplayed()
        assertTrue(onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())
    }

    @Test fun subjectRenameIsStillReachableAfterLongHold() = with(rule) {
        app(); subjectActions("Personal")
        modal("Rename").performClick(); awaitText("Rename subject")
        modal("Cancel").performClick(); settle()
        assertTrue(runBlocking { repo.folders().first().any { it.name == "Personal" } })
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class SubjectSettingsPhoneShots : SubjectSettingsNavigationBase() { override val usesDrawer = true }

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = android.app.Application::class)
class SubjectSettingsTabletShots : SubjectSettingsNavigationBase() { override val usesDrawer = false }
