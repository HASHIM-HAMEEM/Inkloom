package com.hashim.notepad.ui

import android.content.ClipData
import android.content.ClipDescription
import android.view.DragEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.DragEventBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LibraryNativeDragEventTest {
    private val item = LibraryDragItem("pdf-1", "Lecture PDF", "science")
    private val destination = SubjectDropTarget(
        key = "studio",
        folderId = "studio",
        label = "Studio",
        bounds = Rect(100f, 100f, 240f, 240f),
        priority = 200,
    )

    private fun event(
        action: Int,
        session: NativeLibraryDragSession,
        x: Float = 0f,
        y: Float = 0f,
        mime: String = LIBRARY_DRAG_MIME,
        localState: Any = session,
        result: Boolean = false,
    ): DragEvent {
        val clipDescription = ClipDescription("test", arrayOf(mime))
        val clipData = ClipData(clipDescription, ClipData.Item(""))
        return DragEventBuilder.newBuilder()
            .setAction(action)
            .setX(x)
            .setY(y)
            .setLocalState(localState)
            .setClipDescription(clipDescription)
            .setClipData(clipData)
            .setResult(result)
            .build()
    }

    @Test
    fun sourceTransferUsesInternalMimeAndSameWindowSessionOnly() {
        val session = NativeLibraryDragSession(item)
        val transfer = nativeLibraryTransferData(session)

        assertEquals(LIBRARY_DRAG_MIME, transfer.clipData.description.getMimeType(0))
        assertEquals("", transfer.clipData.getItemAt(0).text)
        assertSame(session, transfer.localState)
        assertEquals(0, transfer.flags)
        assertNull(transfer.clipData.getItemAt(0).uri)
        assertEquals(item, session.item)
    }

    @Test
    fun nativeStartedLocationDropAndEndedRouteCommitsOnce() {
        val state = LibraryDragState()
        state.register(destination)
        var committed: LibraryDropRequest? = null
        val session = NativeLibraryDragSession(item) { committed = it }
        val dispatcher = LibraryNativeDragEventDispatcher(state)

        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_STARTED, session)))
        assertEquals(item, state.item)
        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_ENTERED, session, 120f, 120f)))
        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_LOCATION, session, 160f, 160f)))
        assertEquals(Offset(160f, 160f), state.pointer)

        // The stable root also owns cells which appeared after Android dispatched STARTED.
        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DROP, session, 160f, 160f)))
        assertEquals(destination.folderId, committed!!.folderId)
        assertFalse(dispatcher.dispatch(event(DragEvent.ACTION_DROP, session, 160f, 160f)))
        assertNull(state.finishNative(session, destination.key, Offset(160f, 160f)))

        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_ENDED, session, result = true)))
        assertNull(state.item)
        assertNull(state.hovered)
    }

    @Test
    fun nativeEndedCancelsWhenNoDropWasDelivered() {
        val state = LibraryDragState()
        val session = NativeLibraryDragSession(item)
        val dispatcher = LibraryNativeDragEventDispatcher(state)

        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_STARTED, session)))
        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_LOCATION, session, 600f, 600f)))
        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_ENDED, session)))
        assertNull(state.item)
        assertEquals(Offset.Zero, state.pointer)
        assertNull(state.hovered)
    }

    @Test
    fun foreignMimeAndForeignLocalStateNeverStartOrCommit() {
        val state = LibraryDragState()
        val dispatcher = LibraryNativeDragEventDispatcher(state)
        val session = NativeLibraryDragSession(item)
        val foreign = NativeLibraryDragSession(item.copy(id = "other"))

        assertFalse(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_STARTED, session, mime = "text/plain")))
        assertNull(state.item)
        assertFalse(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_STARTED, session, localState = Any())))
        assertNull(state.item)

        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_STARTED, session)))
        assertNull(state.finishNative(foreign, destination.key, Offset(160f, 160f)))
        dispatcher.dispatch(event(DragEvent.ACTION_DRAG_ENDED, session))
    }

    @Test fun lateTargetAndRecycledSourceAcceptOnlyOneDrop() {
        val state = LibraryDragState()
        var writes = 0
        val session = NativeLibraryDragSession(item) { writes++ }
        val dispatcher = LibraryNativeDragEventDispatcher(state)
        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_STARTED, session)))
        state.unregisterSource(item.id)
        state.register(destination)
        assertTrue(dispatcher.dispatch(event(DragEvent.ACTION_DROP, session, 101f, 101f)))
        assertFalse(dispatcher.dispatch(event(DragEvent.ACTION_DROP, session, 101f, 101f)))
        assertEquals(1, writes)
    }

    @Test fun invalidSameSubjectAndCanceledDropsNeverWrite() {
        for (mode in listOf("same", "outside", "canceled")) {
            val state = LibraryDragState()
            state.register(if (mode == "same") destination.copy(folderId = item.folderId) else destination)
            var writes = 0
            val session = NativeLibraryDragSession(item) { writes++ }
            val dispatcher = LibraryNativeDragEventDispatcher(state)
            dispatcher.dispatch(event(DragEvent.ACTION_DRAG_STARTED, session))
            if (mode == "canceled") state.cancel()
            val p = if (mode == "outside") 900f else 160f
            assertFalse(dispatcher.dispatch(event(DragEvent.ACTION_DROP, session, p, p)))
            dispatcher.dispatch(event(DragEvent.ACTION_DRAG_ENDED, session))
            assertEquals(0, writes)
            assertNull(state.item)
        }
    }

    @Test fun rootCoordinatesStayUnshiftedAndExitClearsHover() {
        val state = LibraryDragState()
        state.register(destination.copy(key = "low", priority = 1))
        state.register(destination)
        val session = NativeLibraryDragSession(item)
        val dispatcher = LibraryNativeDragEventDispatcher(state)
        dispatcher.dispatch(event(DragEvent.ACTION_DRAG_STARTED, session))
        dispatcher.dispatch(event(DragEvent.ACTION_DRAG_LOCATION, session, 101f, 101f))
        assertEquals(Offset(101f, 101f), state.pointer)
        assertEquals(destination.key, state.hovered?.key)
        dispatcher.dispatch(event(DragEvent.ACTION_DRAG_EXITED, session))
        assertNull(state.hovered)
    }

    @Test fun backCancelsNativeShadowAndWrongSessionCannotEndAnotherDrag() {
        val state = LibraryDragState()
        var platformCancels = 0
        state.cancelPlatformDrag = { platformCancels++ }
        val session = NativeLibraryDragSession(item)
        val other = NativeLibraryDragSession(item.copy(id = "other"))
        val dispatcher = LibraryNativeDragEventDispatcher(state)
        dispatcher.dispatch(event(DragEvent.ACTION_DRAG_STARTED, session))
        assertFalse(dispatcher.dispatch(event(DragEvent.ACTION_DRAG_ENDED, other)))
        assertEquals(item, state.item)
        state.cancel()
        dispatcher.dispatch(event(DragEvent.ACTION_DRAG_ENDED, session))
        assertEquals(1, platformCancels)
    }
}
