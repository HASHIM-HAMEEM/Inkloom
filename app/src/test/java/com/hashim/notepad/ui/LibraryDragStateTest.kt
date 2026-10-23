package com.hashim.notepad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class LibraryDragStateTest {
    private val item = LibraryDragItem("pdf-1", "Lecture PDF", "science")
    private fun target(key: String = "studio", folder: String? = "studio", priority: Int = 0) =
        SubjectDropTarget(key, folder, folder ?: "No subject", Rect(264f, 20f, 420f, 72f), priority)

    @Test fun rootCoordinatesAllowDroppingAcrossSidebarAndContent() {
        val state = LibraryDragState()
        state.register(target())
        state.start(item, Offset(700f, 500f))
        state.moveTo(Offset(320f, 40f))
        val drop = state.finish()!!
        assertEquals("pdf-1", drop.item.id)
        assertEquals("studio", drop.folderId)
        assertNull(state.item)
        assertNull(state.hovered)
    }
    @Test fun releaseOutsideASubjectDoesNotMove() {
        val state = LibraryDragState()
        state.register(target())
        state.start(item, Offset(700f, 500f))
        assertNull(state.finish())
    }
    @Test fun cancelClearsEveryTransientState() {
        val state = LibraryDragState()
        state.register(target())
        state.start(item, Offset(320f, 40f))
        state.cancel()
        assertNull(state.item)
        assertNull(state.hovered)
        assertEquals(Offset.Zero, state.pointer)
        assertNull(state.finish())
    }
    @Test fun sameSubjectDropIsANoOp() {
        val state = LibraryDragState()
        state.register(target(folder = "science"))
        state.start(item, Offset(320f, 40f))
        assertNull(state.finish())
    }
    @Test fun noSubjectIsAnExplicitDestinationNotTheAllFilter() {
        val state = LibraryDragState()
        state.register(target("none", null))
        state.start(item, Offset(320f, 40f))
        val drop = state.finish()!!
        assertNull(drop.folderId)
        assertEquals("No subject", drop.label)
    }
    @Test fun disappearingSubjectCannotAcceptDrop() {
        val state = LibraryDragState()
        state.register(target())
        state.start(item, Offset(320f, 40f))
        state.unregister("studio")
        assertNull(state.hovered)
        assertNull(state.finish())
    }
    @Test fun visibleShelfHasPriorityOverUnderlyingHeader() {
        val state = LibraryDragState()
        state.register(target("header", "science", 50))
        state.register(target("shelf", "studio", 200))
        state.start(item, Offset(320f, 40f))
        assertEquals("studio", state.finish()!!.folderId)
    }
    @Test fun sourceRecyclingDoesNotDestroyTheRootOwnedDrag() {
        val state = LibraryDragState()
        var movedId: String? = null
        val source = LibraryDragSource(item, Rect(600f, 300f, 900f, 550f)) { movedId = it.item.id }
        state.registerSource(source)
        val heldSource = state.sourceAt(Offset(700f, 400f))!!
        state.start(heldSource.item, Offset(700f, 400f))
        state.unregisterSource(item.id)
        assertNull(state.sourceAt(Offset(700f, 400f)))
        assertEquals(item, state.item)
        state.register(target())
        state.moveTo(Offset(320f, 40f))
        heldSource.onDrop(state.finish()!!)
        assertEquals("pdf-1", movedId)
    }
    @Test fun edgeScrollUsesPhysicalDirectionInLtr() {
        assertEquals(-10, subjectShelfScrollStep(-1, false))
        assertEquals(10, subjectShelfScrollStep(1, false))
        assertEquals(0, subjectShelfScrollStep(0, false))
    }
    @Test fun edgeScrollReversesForRtl() {
        assertEquals(10, subjectShelfScrollStep(-1, true))
        assertEquals(-10, subjectShelfScrollStep(1, true))
        assertEquals(0, subjectShelfScrollStep(0, true))
    }
}
