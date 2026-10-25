package com.hashim.notepad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class PdfReadAnchorCoordinatorTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun navigationIsConsumedOnceAndMetadataDoesNotScroll() {
        val coordinator = PdfReadAnchorCoordinator()
        val ids = listOf("page-a", "page-b", "page-c")
        coordinator.setNavigationIntent("document", "page-b")

        assertEquals(PdfReadAnchorScroll(index = 1, offset = 0), coordinator.reconcile(ids))
        assertNull("same page identities are metadata-only", coordinator.reconcile(ids))
        assertNull("the same navigation intent cannot replay", coordinator.reconcile(ids))
    }

    @Test
    fun reorderRetainsPageIdentityAndOffsetAndDeletionUsesNearestIndex() {
        val coordinator = PdfReadAnchorCoordinator()
        val original = listOf("page-a", "page-b", "page-c", "page-d")
        coordinator.setNavigationIntent("document", "page-a")
        assertEquals(PdfReadAnchorScroll(0, 0), coordinator.reconcile(original))

        coordinator.observe(original, index = 2, offset = 37)
        val reordered = listOf("page-d", "page-a", "page-c", "page-b")
        assertEquals(PdfReadAnchorScroll(index = 2, offset = 37), coordinator.reconcile(reordered))

        coordinator.observe(reordered, index = 2, offset = 19)
        val afterDeletion = listOf("page-d", "page-a", "page-b")
        assertEquals(PdfReadAnchorScroll(index = 2, offset = 0), coordinator.reconcile(afterDeletion))
    }

    @Test
    fun nativeComposeLazyListStableKeysKeepVisiblePageDuringReorderAndMetadataUpdate() {
        var pageIds by mutableStateOf(listOf("page-a", "page-b", "page-c", "page-d"))
        rule.setContent {
            val state = rememberLazyListState()
            LazyColumn(state = state, modifier = Modifier.testTag("reader-list")) {
                items(pageIds, key = { it }) { pageId ->
                    Box(
                        Modifier
                            .testTag("reader-$pageId")
                            .fillMaxWidth()
                            .height(180.dp),
                    )
                }
            }
        }

        rule.onNodeWithTag("reader-list")
            .performScrollToNode(hasTestTag("reader-page-c"))
        rule.onNodeWithTag("reader-page-c").assertIsDisplayed()
        rule.runOnIdle {
            pageIds = listOf("page-d", "page-a", "page-c", "page-b")
        }
        rule.waitForIdle()
        rule.onNodeWithTag("reader-page-c").assertIsDisplayed()

        rule.runOnIdle {
            // A metadata-only emission has equal page identities and must not be represented by a
            // second list item or an explicit scroll command.
            pageIds = pageIds.toList()
        }
        rule.waitForIdle()
        rule.onNodeWithTag("reader-page-c").assertIsDisplayed()
    }
}
