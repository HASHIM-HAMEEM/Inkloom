package com.hashim.notepad.ink

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.data.InkTimestamp
import com.hashim.notepad.data.PageImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Native-device coverage for the real InkSurfaceView touch route. The host Robolectric fixture
 * is intentionally not a substitute: androidx.ink's JNI library is unavailable in the host VM.
 */
@RunWith(AndroidJUnit4::class)
class InkSurfaceAccessibilityInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun confirmedFingerTapDispatchesExactlyOneViewClick() {
        withSurface { view ->
            val clicks = AtomicInteger(0)
            val clickObserved = CountDownLatch(1)
            onMain {
                view.setOnClickListener {
                    clicks.incrementAndGet()
                    clickObserved.countDown()
                }
            }

            val downTime = SystemClock.uptimeMillis()
            send(view, MotionEvent.ACTION_DOWN, downTime, downTime, 120f, 120f)
            send(view, MotionEvent.ACTION_UP, downTime, downTime + 40L, 120f, 120f)
            assertTrue("confirmed finger tap did not dispatch a click", clickObserved.await(2, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertEquals("a confirmed finger tap must dispatch exactly one click", 1, clicks.get())
        }
    }

    @Test
    fun audioLinkedTapSeeksExactlyOnceAndClicksWithoutCreatingInk() {
        withSurface { view ->
            val clicks = AtomicInteger(0)
            val seeks = AtomicInteger(0)
            val inkChanges = AtomicInteger(0)
            val clickObserved = CountDownLatch(1)
            val tap = floatArrayOf(150f, 150f)
            onMain {
                val page = "audio-click-page"
                val image = "audio-click-image"
                view.setRevealPage(page)
                view.setPageImages(page, listOf(PageImage(image, page, "asset", 100f, 100f, 120f, 120f, 1L, "")))
                view.setAudioPlayback(page, 0L, listOf(InkTimestamp("recording", page, "image", image, 250L)))
                view.onAudioSeekRequested = { target ->
                    assertEquals(250L, target)
                    seeks.incrementAndGet()
                }
                view.onStrokesChanged = { inkChanges.incrementAndGet() }
                view.setOnClickListener { clicks.incrementAndGet(); clickObserved.countDown() }
                // Sample the production transform, not a guessed pixel position.
                val field = InkSurfaceView::class.java.getDeclaredField("pageToView").apply { isAccessible = true }
                (field.get(view) as android.graphics.Matrix).mapPoints(tap)
            }
            val downTime = SystemClock.uptimeMillis()
            send(view, MotionEvent.ACTION_DOWN, downTime, downTime, tap[0], tap[1])
            send(view, MotionEvent.ACTION_UP, downTime, downTime + 40L, tap[0], tap[1])
            assertTrue("audio-linked tap did not produce its confirmed click", clickObserved.await(2, TimeUnit.SECONDS))
            instrumentation.waitForIdleSync()
            assertEquals(1, clicks.get())
            assertEquals("existing audio seek must not be consumed or repeated", 1, seeks.get())
            assertEquals("navigation tap must not create ink", 0, inkChanges.get())
            onMain { assertEquals(0, view.strokes().size) }
        }
    }

    @Test
    fun fingerDragDoesNotDispatchViewClick() {
        withSurface { view ->
            val clicks = AtomicInteger(0)
            onMain { view.setOnClickListener { clicks.incrementAndGet() } }

            val downTime = SystemClock.uptimeMillis()
            send(view, MotionEvent.ACTION_DOWN, downTime, downTime, 120f, 120f)
            send(view, MotionEvent.ACTION_MOVE, downTime, downTime + 40L, 260f, 260f)
            send(view, MotionEvent.ACTION_UP, downTime, downTime + 80L, 300f, 300f)
            assertNoClickAfterConfirmedTapWindow(clicks)
            assertEquals("a finger drag must not dispatch a click", 0, clicks.get())
        }
    }

    @Test
    fun imageObjectEditingConsumesTapAndDragWithoutViewClick() {
        withSurface { view ->
            val clicks = AtomicInteger(0)
            onMain {
                view.setOnClickListener { clicks.incrementAndGet() }
                // This image maps to approximately (100..220 px) in the measured 600 px surface.
                // Its path is intentionally empty: touch routing does not require bitmap decoding.
                view.setPageImages(
                    "instrumented-page",
                    listOf(
                        PageImage(
                            id = "instrumented-image",
                            pageId = "instrumented-page",
                            assetId = "instrumented-asset",
                            xPt = 100f,
                            yPt = 100f,
                            wPt = 120f,
                            hPt = 120f,
                            updatedAt = 1L,
                            localPath = "",
                        ),
                    ),
                )
                view.enterImageObjectEditMode("instrumented-image")
            }
            instrumentation.waitForIdleSync()

            val downTime = SystemClock.uptimeMillis()
            send(view, MotionEvent.ACTION_DOWN, downTime, downTime, 150f, 150f)
            send(view, MotionEvent.ACTION_MOVE, downTime, downTime + 40L, 190f, 190f)
            send(view, MotionEvent.ACTION_UP, downTime, downTime + 80L, 190f, 190f)
            assertNoClickAfterConfirmedTapWindow(clicks)
            assertEquals("image-object editing must consume the contact", 0, clicks.get())
        }
    }

    private fun withSurface(block: (InkSurfaceView) -> Unit) {
        var view: InkSurfaceView? = null
        try {
            onMain {
                // The constructor eagerly initializes androidx.ink's native layer; keep it on the
                // instrumentation main thread just like production View construction.
                view = InkSurfaceView(context)
                // Give the real view a non-zero target size so its production page transform is used.
                val width = 600
                val height = 800
                view!!.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                view!!.layout(0, 0, width, height)
            }
            instrumentation.waitForIdleSync()
            block(requireNotNull(view))
        } finally {
            onMain {
                view?.let { target ->
                    target.setOnClickListener(null)
                    // InkSurfaceView releases/cancels its native wet layer and unregisters native image
                    // state from onDetachedFromWindow; construction here uses no Activity lifecycle.
                    runCatching {
                        InkSurfaceView::class.java.getDeclaredMethod("onDetachedFromWindow").apply {
                            isAccessible = true
                        }.invoke(target)
                    }
                }
            }
            instrumentation.waitForIdleSync()
        }
    }

    private fun assertNoClickAfterConfirmedTapWindow(clicks: AtomicInteger) {
        instrumentation.waitForIdleSync()
        val timerObserved = CountDownLatch(1)
        val delay = ViewConfiguration.getDoubleTapTimeout().toLong() + 150L
        onMain {
            Handler(Looper.getMainLooper()).postDelayed({ timerObserved.countDown() }, delay)
        }
        assertTrue("main-thread confirmed-tap window did not elapse", timerObserved.await(2, TimeUnit.SECONDS))
        instrumentation.waitForIdleSync()
        assertEquals("no click should be scheduled after the confirmed-tap window", 0, clicks.get())
    }

    private fun send(view: InkSurfaceView, action: Int, downTime: Long, eventTime: Long, x: Float, y: Float) {
        onMain {
            val properties = MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
            val coordinates = MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 1f
                size = 1f
            }
            MotionEvent.obtain(
                downTime,
                eventTime,
                action,
                1,
                arrayOf(properties),
                arrayOf(coordinates),
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            ).also { event ->
                try {
                    view.onTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }
        instrumentation.waitForIdleSync()
    }

    private fun onMain(block: () -> Unit) {
        instrumentation.runOnMainSync(block)
    }
}
