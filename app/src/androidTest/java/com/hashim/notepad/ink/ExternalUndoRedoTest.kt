package com.hashim.notepad.ink

import com.hashim.notepad.data.PageImage
import com.hashim.notepad.MainActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExternalUndoRedoTest {
    @Test
    fun externalRepositoryActionCanBeUndoneAndRedone() {
        withView { view ->
            var currentValue = "edited"
            view.recordExternalAction(
                undoAction = { currentValue = "original" },
                redoAction = { currentValue = "edited" },
            )

            view.undo()
            assertEquals("original", currentValue)
            assertEquals(true, view.canRedo())

            view.redo()
            assertEquals("edited", currentValue)
            assertEquals(true, view.canUndo())
            assertEquals(false, view.canRedo())
        }
    }

    @Test
    fun pageImageAdditionCanBeUndoneAndRedone() {
        withView { view ->
            var pageImages = emptyList<PageImage>()
            view.onPageImagesChanged = { pageImages = it }
            val image = PageImage("image", "page", "asset", 10f, 20f, 80f, 60f, 1L, "/missing/image.png")

            view.addPageImage(image)
            assertEquals(listOf(image), pageImages)

            view.undo()
            assertEquals(emptyList<PageImage>(), pageImages)
            assertEquals(true, view.canRedo())

            view.redo()
            assertEquals(listOf(image), pageImages)
        }
    }

    @Test
    fun imageObjectEditConsumesMoveWithoutCreatingInkAndCanExitToDrawing() {
        withView { view ->
            view.layout(0, 0, 1000, 1200)
            view.setPageGeometry(595f, 842f, com.hashim.notepad.data.PageKind.BLANK)
            view.brushSpec = BrushSpec(InkTool.PEN, 0xFF111111.toInt(), 2.5f)
            var bounds: android.graphics.RectF? = null
            var savedImages = emptyList<PageImage>()
            view.onSelectionBoundsChanged = { bounds = it }
            view.onPageImagesChanged = { savedImages = it }
            val image = PageImage("image", "page", "asset", 100f, 120f, 160f, 100f, 1L, "/missing/image.png")

            view.addPageImage(image)
            assertTrue(view.isImageObjectEditMode())
            val before = view.strokes()
            val start = requireNotNull(bounds)
            val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, start.centerX(), start.centerY(), 0)
            val move = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_MOVE, start.centerX() + 40f, start.centerY() + 20f, 0)
            val up = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_UP, start.centerX() + 40f, start.centerY() + 20f, 0)
            try {
                assertTrue(view.dispatchTouchEvent(down))
                assertTrue(view.dispatchTouchEvent(move))
                assertTrue(view.dispatchTouchEvent(up))
            } finally {
                down.recycle(); move.recycle(); up.recycle()
            }
            assertEquals(before, view.strokes())
            assertNotEquals(image.xPt, savedImages.single().xPt)

            view.exitImageObjectEditMode()
            assertFalse(view.isImageObjectEditMode())
        }
    }

    private fun withView(block: (InkSurfaceView) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> block(InkSurfaceView(activity)) }
        }
    }
}
