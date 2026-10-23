package com.hashim.notepad.ui.shots

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.ui.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * These are host-side gesture/screenshot guards. Robolectric can send the touch stream but does
 * not provide Android's cross-View DragEvent dispatch, so native lifecycle behavior is asserted
 * by LibraryNativeDragEventTest with real framework DragEvent objects instead of a fake overlay.
 */
abstract class LibraryDragGestureBase : RealAppShotsBase() {
    protected val repo: NotePadRepository
        get() = NotePadRepository.get(ApplicationProvider.getApplicationContext<Context>())
    protected fun notebookId() = runBlocking { repo.notebooks().first().first { it.title == "Cell Biology" }.id }
    protected fun storedFolder(id: String) = runBlocking { repo.notebooks().first().first { it.id == id }.folderId }

    protected fun exerciseNativeSourceTouch(id: String, cancel: Boolean = false) {
        // Android/Compose recognizes a hold through its timeout, not solely MotionEvent timestamps.
        // Send down separately so the detector can run before move/up are delivered.
        rule.onNodeWithTag("library-drag-$id").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(750)
        rule.waitForIdle()
        rule.onNodeWithTag("library-drag-$id").performTouchInput {
            advanceEventTime(750)
            moveBy(Offset(0f, 1f))
            if (cancel) cancel() else up()
        }
        rule.waitForIdle()
        // A host touch test must never mistake the old pointer ghost for a native drag result.
        rule.onAllNodesWithText("Drop into a subject").assertCountEquals(0)
        rule.onAllNodesWithText("Browse pages").assertCountEquals(0)
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.PHONE, application = android.app.Application::class)
class LibraryPhoneDragShots : LibraryDragGestureBase() {
    @Test fun nativeSourceLongPressDoesNotOpenTheNotebookOnHostTouch() {
        rule.app()
        val id = notebookId()
        val original = storedFolder(id)
        exerciseNativeSourceTouch(id)
        assertEquals(original, storedFolder(id))
        rule.onNodeWithTag("library-drag-$id").assertIsDisplayed()
    }

    @Test fun nativeSourceCancellationDoesNotCommitAMove() {
        rule.app()
        val id = notebookId()
        val original = storedFolder(id)
        exerciseNativeSourceTouch(id, cancel = true)
        assertEquals(original, storedFolder(id))
        rule.onNodeWithTag("library-drag-$id").assertIsDisplayed()
    }

    @Test fun plainLibraryInPaperTheme() {
        rule.app(ThemeMode.SEPIA)
        capture("Library_plain_paper_phone")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = Devices.TABLET, application = android.app.Application::class)
class LibraryTabletDragShots : LibraryDragGestureBase() {
    @Test fun nativeSourceTouchDoesNotOpenTheNotebookOnTablet() {
        rule.app()
        val id = notebookId()
        val original = storedFolder(id)
        exerciseNativeSourceTouch(id)
        assertEquals(original, storedFolder(id))
        rule.onNodeWithTag("library-drag-$id").assertIsDisplayed()
    }
}
