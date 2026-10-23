package com.hashim.notepad.ui

import android.content.ClipData
import android.content.ClipDescription
import android.view.DragEvent
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.DragEventBuilder

/** Dispatches framework DragEvents through the real ComposeView target tree, not state.finish(). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class LibraryNativeComposeDropTest {
    @get:Rule val rule = createComposeRule()
    private val item = LibraryDragItem("document", "Private PDF", "old")
    private fun event(action: Int, session: NativeLibraryDragSession, point: Offset = Offset.Zero) =
        DragEventBuilder.newBuilder().setAction(action).setX(point.x).setY(point.y)
            .setLocalState(session)
            .setClipDescription(ClipDescription("library", arrayOf(LIBRARY_DRAG_MIME)))
            .setClipData(ClipData(ClipDescription("library", arrayOf(LIBRARY_DRAG_MIME)), ClipData.Item("")))
            .build()

    @Test fun dynamicallyShownShelfReceivesTheSingleNativeDropInRootCoordinates() {
        val state = LibraryDragState()
        var view: View? = null
        var committed: LibraryDropRequest? = null
        var writes = 0
        val session = NativeLibraryDragSession(item) { committed = it; writes++ }
        rule.setContent {
            view = LocalView.current
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                CompositionLocalProvider(LocalLibraryDragState provides state) {
                    Box(Modifier.fillMaxSize().libraryDragGestures(state, enabled = true)) {
                        if (state.item != null) {
                            Box(Modifier.offset(80.dp, 160.dp).size(120.dp, 64.dp)
                                .librarySubjectDropTarget("dynamic", "new", "New subject", 200))
                        }
                    }
                }
            }
        }
        rule.runOnIdle { assertTrue(view!!.dispatchDragEvent(event(DragEvent.ACTION_DRAG_STARTED, session))) }
        rule.waitForIdle()
        val destination = rule.onNodeWithTag("subject-drop-dynamic").fetchSemanticsNode().boundsInRoot.center
        rule.runOnIdle { view!!.dispatchDragEvent(event(DragEvent.ACTION_DRAG_LOCATION, session, destination)) }
        rule.runOnIdle { assertEquals("dynamic", state.hovered?.key) }
        rule.runOnIdle { view!!.dispatchDragEvent(event(DragEvent.ACTION_DRAG_LOCATION, session, Offset(1f, 1f))) }
        rule.runOnIdle { assertNull(state.hovered) }
        rule.runOnIdle { view!!.dispatchDragEvent(event(DragEvent.ACTION_DRAG_LOCATION, session, destination)) }
        rule.runOnIdle { assertTrue(view!!.dispatchDragEvent(event(DragEvent.ACTION_DROP, session, destination))) }
        rule.runOnIdle { view!!.dispatchDragEvent(event(DragEvent.ACTION_DRAG_ENDED, session)) }
        rule.waitForIdle()
        assertEquals(1, writes)
        assertEquals("new", committed?.folderId)
        assertNull(state.item)
    }

    @Test fun invalidNativeDropAndBackCancellationNeverCommit() {
        val state = LibraryDragState()
        var view: View? = null
        var writes = 0
        val session = NativeLibraryDragSession(item) { writes++ }
        rule.setContent {
            view = LocalView.current
            NotePadTheme(ThemeMode.LIGHT, dynamic = false) {
                CompositionLocalProvider(LocalLibraryDragState provides state) {
                    Box(Modifier.fillMaxSize().libraryDragGestures(state, true))
                }
            }
        }
        rule.runOnIdle { assertTrue(view!!.dispatchDragEvent(event(DragEvent.ACTION_DRAG_STARTED, session))) }
        rule.runOnIdle { assertFalse(view!!.dispatchDragEvent(event(DragEvent.ACTION_DROP, session, Offset(80f, 100f)))) }
        rule.runOnIdle { state.cancel() }
        rule.runOnIdle { view!!.dispatchDragEvent(event(DragEvent.ACTION_DRAG_ENDED, session)) }
        assertEquals(0, writes)
        assertNull(state.item)
    }
}
