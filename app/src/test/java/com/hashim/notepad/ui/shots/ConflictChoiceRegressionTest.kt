package com.hashim.notepad.ui.shots

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.sync.*
import com.hashim.notepad.ui.AccountScreen
import com.hashim.notepad.ui.NotePadTheme
import com.hashim.notepad.ui.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-port-mdpi", application = Application::class)
class ConflictChoiceRegressionTest : RealAppShotsBase() {
    @Test fun conflictDialogKeepsBothChoicesVisible() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sync = SyncManager.get(context)
        (sync.auth.session as MutableStateFlow<Session?>).value =
            Session("audit-user", "fixture@example.test", "synthetic", "synthetic", Long.MAX_VALUE)
        (sync.status as MutableStateFlow<SyncStatus>).value = SyncStatus(SyncState.IDLE)
        rule.setContent {
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) { AccountScreen(onBack = {}) }
        }
        rule.settle()
        val conflicts = listOf(SyncConflictSummary("text_blocks", "audit-row", 2, "synthetic-fingerprint", "this device"))
        // The screen refreshes its real local conflict store on entry. Supply synthetic display
        // state after that refresh; no authentication or conflict-resolution action is invoked.
        rule.waitUntil(15_000) {
            val exists = rule.onAllNodesWithText("text_blocks · audit-row", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
            if (!exists) (sync.conflicts as MutableStateFlow<List<SyncConflictSummary>>).value = conflicts
            exists
        }
        rule.onAllNodesWithText("text_blocks · audit-row", useUnmergedTree = true)
            .onFirst().performScrollTo().performClick()
        rule.settle()
        for (label in listOf("Keep this device", "Use this cloud version", "Cancel")) {
            val node = rule.onAllNodesWithText(label, useUnmergedTree = true).onFirst()
            node.assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertFalse("Conflict choice must be readable: $label", layouts.any { layout ->
                (0 until layout.lineCount).any { layout.isLineEllipsized(it) }
            })
        }
    }
}
