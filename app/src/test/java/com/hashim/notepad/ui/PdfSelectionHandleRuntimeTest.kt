package com.hashim.notepad.ui

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w600dp-h600dp-xhdpi", application = android.app.Application::class)
class PdfSelectionHandleRuntimeTest {
    @get:Rule val rule = createComposeRule()

    private data class PixelBounds(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val width: Int get() = right - left + 1
        val height: Int get() = bottom - top + 1
        val centerX: Float get() = (left + right) / 2f
        val centerY: Float get() = (top + bottom) / 2f
    }

    private data class RenderedHandle(
        val density: Float,
        val zoom: Float,
        val rotation: Int,
        val outwardX: Float,
        val anchorInRoot: Offset,
        val bounds: PixelBounds,
        val image: androidx.compose.ui.graphics.ImageBitmap,
    )

    private val handleColor = Color(0xFF185ABC)
    private val canvasSizeDp = 180.dp
    private val anchorDp = Offset(68f, 72f)
    private data class RenderSpec(val density: Float, val zoom: Float, val rotation: Int, val outwardX: Float)
    private var renderSpec by mutableStateOf(RenderSpec(1f, 1f, 0, 1f))
    private var renderContentInstalled = false

    @Test
    fun nativeCanvasKeepsSolidVisualBoundsStableAcrossAncestorZoomAndDensity() {
        val renders = buildList {
            listOf(1f, 2f, 3f).forEach { density ->
                listOf(1f, 2f, 3f).forEach { zoom ->
                    add(renderHandle(density = density, zoom = zoom, saveShot = density == 2f))
                }
            }
        }

        val reference = renders.first()
        renders.forEach { render ->
            assertTrue("Native capture must contain a solid handle", render.bounds.width > 4)
            assertTrue("Native capture must contain a solid handle", render.bounds.height > 4)
            assertTrue(
                "Visual width changed in dp at density=${render.density}, zoom=${render.zoom}",
                abs(render.bounds.width / render.density - reference.bounds.width / reference.density) <= 2.5f,
            )
            assertTrue(
                "Visual height changed in dp at density=${render.density}, zoom=${render.zoom}",
                abs(render.bounds.height / render.density - reference.bounds.height / reference.density) <= 2.5f,
            )
            assertTrue(
                "Anchor drifted in dp at density=${render.density}, zoom=${render.zoom}",
                abs(render.bounds.left / render.density - reference.bounds.left / reference.density) <= 2.5f,
            )
            assertTrue(
                "Anchor drifted vertically in dp at density=${render.density}, zoom=${render.zoom}",
                abs(render.bounds.top / render.density - reference.bounds.top / reference.density) <= 2.5f,
            )
            assertTrue(
                "Solid glyph unexpectedly contains a transparent/white interior",
                darkPixelCount(render.image) > render.bounds.width * render.bounds.height / 5,
            )
            assertSolidBulb(render)
        }
    }

    @Test
    fun nativeCanvasRendersEveryQuarterTurnAndMirrorsOutwardDirection() {
        val rotations = listOf(0, 90, 180, 270).map { rotation ->
            renderHandle(density = 2f, zoom = 2f, rotation = rotation, outwardX = 1f)
        }
        rotations.forEach { render ->
            assertTrue("rotation=${render.rotation} produced no visible glyph", render.bounds.width > 4)
            assertTrue("rotation=${render.rotation} produced no visible glyph", render.bounds.height > 4)
            assertTrue(
                "rotation=${render.rotation} glyph is not solid",
                darkPixelCount(render.image) > render.bounds.width * render.bounds.height / 5,
            )
        }

        val ltr = renderHandle(density = 2f, zoom = 2f, rotation = 0, outwardX = 1f)
        val rtl = renderHandle(density = 2f, zoom = 2f, rotation = 0, outwardX = -1f)
        assertTrue(
            "RTL outwardX did not mirror the bulb around its anchor",
            ltr.bounds.centerX > rtl.bounds.centerX + 4f,
        )
        assertNotNull(ltr.image)
        assertNotNull(rtl.image)
    }

    @Test
    fun transformedNativeTouchUsesInverseZoomAndPreservesGrabOffset() {
        val density = 2f
        val zoom = 3f
        val screenAnchor = Offset(anchorDp.x * density, anchorDp.y * density)
        val localAnchor = screenAnchor / zoom
        val fingerOffset = Offset(8f * density, 12f * density)
        val dragDelta = Offset(18f * density, 10f * density)
        var observedDown: Offset? = null
        var observedEffective: Offset? = null
        val hitRadius = pdfSelectionHandleMetrics(density, zoom).hitRadiusPx

        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                Box(
                    Modifier
                        .requiredSize(canvasSizeDp)
                        .background(Color.White)
                        .testTag("touch-root"),
                ) {
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                transformOrigin = TransformOrigin(0f, 0f)
                                scaleX = zoom
                                scaleY = zoom
                            }
                            // Match PdfReadScreen: pointer input is inside the ancestor zoom layer.
                            .pointerInputForHandle(
                                anchor = localAnchor,
                                hitRadius = hitRadius,
                                onDown = { observedDown = it },
                                onEffectiveMove = { observedEffective = it },
                            ),
                    ) {
                        drawPdfSelectionHandle(
                            anchor = localAnchor,
                            outwardX = 1f,
                            rotation = 0,
                            density = density,
                            ancestorZoom = zoom,
                            color = handleColor,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()

        val downScreen = screenAnchor + fingerOffset
        val expectedDownLocal = localAnchor + fingerOffset / zoom
        val expectedEffectiveLocal = localAnchor + dragDelta / zoom
        rule.onNodeWithTag("touch-root").performTouchInput {
            down(downScreen)
            advanceEventTime(16L)
            moveTo(downScreen + dragDelta)
            advanceEventTime(16L)
            up()
        }
        rule.waitForIdle()

        assertNotNull("Transformed canvas did not receive the handle touch", observedDown)
        assertNotNull("Transformed canvas did not receive the drag move", observedEffective)
        assertOffsetClose(expectedDownLocal, observedDown!!, 2.5f, "inverse-zoom DOWN")
        assertOffsetClose(expectedEffectiveLocal, observedEffective!!, 3.5f, "grab-offset drag")
    }

    @Test
    fun fadeOnlyOverlayKeepsPixelBoundsStableAndShowsLatestDragAnchorOnNextFrame() {
        val density = 2f
        val zoom = 2f
        val initialAnchor = Offset(anchorDp.x * density / zoom, anchorDp.y * density / zoom)
        val movedAnchor = initialAnchor + Offset(28f, 0f)
        var visible by mutableStateOf(false)
        var anchor by mutableStateOf(initialAnchor)
        var observedOpacity = 0f

        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                Box(
                    Modifier
                        .requiredSize(canvasSizeDp)
                        .background(Color.White)
                        .testTag("fade-root"),
                ) {
                    PdfSelectionOverlayVisibility(visible = visible, onOpacityChanged = { observedOpacity = it }) {
                        Canvas(
                            Modifier
                                .fillMaxSize()
                                .testTag("fade-handle")
                                .graphicsLayer {
                                    transformOrigin = TransformOrigin(0f, 0f)
                                    scaleX = zoom
                                    scaleY = zoom
                                },
                        ) {
                            drawPdfSelectionHandle(
                                anchor = anchor,
                                outwardX = 1f,
                                rotation = 0,
                                density = density,
                                ancestorZoom = zoom,
                                color = handleColor,
                            )
                        }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(16L)
        rule.waitForIdle()
        rule.runOnIdle { visible = true }
        advanceNativeFrames(4)
        val shownFirst = captureFadeRoot()
        println("Native fade first: opacity=$observedOpacity clock=${rule.mainClock.currentTime}")
        val firstOpacity = observedOpacity
        advanceNativeFrames(2)
        val shownMid = captureFadeRoot()
        println("Native fade middle: opacity=$observedOpacity clock=${rule.mainClock.currentTime}")
        val middleOpacity = observedOpacity
        advanceNativeFrames(6)
        val shownComplete = captureFadeRoot()
        println("Native fade complete: opacity=$observedOpacity clock=${rule.mainClock.currentTime}")
        assertTrue("Fade did not produce a visible intermediate frame", firstOpacity > 0f && firstOpacity < 1f)
        assertTrue("Fade opacity moved backwards", middleOpacity >= firstOpacity)
        assertEquals(1f, observedOpacity, 0.001f)

        val firstBounds = shownFirst.inkBounds()
        val midBounds = shownMid.inkBounds()
        val completeBounds = shownComplete.inkBounds()
        assertSameBounds(firstBounds, midBounds, "fade-in moved the glyph")
        assertSameBounds(firstBounds, completeBounds, "fade-in moved the glyph")

        rule.runOnIdle { anchor = movedAnchor }
        advanceNativeFrames(1)
        val movedBounds = captureFadeRoot().inkBounds()
        assertTrue(
            "Latest drag anchor was delayed behind the 120ms fade",
            movedBounds.left >= completeBounds.left + 20,
        )

        rule.runOnIdle { visible = false }
        advanceNativeFrames(1)
        val exitFirst = captureFadeRoot().inkBounds()
        advanceNativeFrames(2)
        val exitMid = captureFadeRoot().inkBounds()
        assertSameBounds(exitFirst, exitMid, "fade-out moved the glyph")
        rule.mainClock.advanceTimeBy(60L)
        rule.waitForIdle()
    }

    private fun renderHandle(
        density: Float,
        zoom: Float,
        rotation: Int = 0,
        outwardX: Float = 1f,
        saveShot: Boolean = false,
    ): RenderedHandle {
        val anchorInRoot = Offset(anchorDp.x * density, anchorDp.y * density)
        rule.mainClock.autoAdvance = true
        val request = RenderSpec(density, zoom, rotation, outwardX)
        if (renderContentInstalled) {
            rule.runOnIdle { renderSpec = request }
        } else {
            renderSpec = request
            rule.setContent {
                val spec = renderSpec
                val localAnchor = Offset(anchorDp.x * spec.density, anchorDp.y * spec.density) / spec.zoom
                CompositionLocalProvider(LocalDensity provides Density(spec.density)) {
                    Box(
                        Modifier
                            .requiredSize(canvasSizeDp)
                            .background(Color.White)
                            .testTag("handle-root"),
                    ) {
                        Canvas(
                            Modifier.fillMaxSize().graphicsLayer {
                                transformOrigin = TransformOrigin(0f, 0f)
                                scaleX = spec.zoom
                                scaleY = spec.zoom
                            },
                        ) {
                            drawPdfSelectionHandle(
                                anchor = localAnchor,
                                outwardX = spec.outwardX,
                                rotation = spec.rotation,
                                density = spec.density,
                                ancestorZoom = spec.zoom,
                                color = handleColor,
                            )
                        }
                    }
                }
            }
            renderContentInstalled = true
        }
        rule.waitForIdle()
        val image = rule.onNodeWithTag("handle-root").captureToImage()
        if (saveShot) {
            rule.onNodeWithTag("handle-root").captureRoboImage(
                "build/shots/handles/selection-handle-zoom-${zoom.toInt()}.png",
            )
        }
        return RenderedHandle(
            density = density,
            zoom = zoom,
            rotation = rotation,
            outwardX = outwardX,
            anchorInRoot = anchorInRoot,
            bounds = image.inkBounds(),
            image = image,
        )
    }

    private fun advanceNativeFrames(count: Int) {
        repeat(count) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
        }
    }

    private fun captureFadeRoot(): androidx.compose.ui.graphics.ImageBitmap =
        rule.onNodeWithTag("fade-root").captureToImage()

    private fun androidx.compose.ui.graphics.ImageBitmap.inkBounds(): PixelBounds {
        val pixels = IntArray(width * height)
        readPixels(buffer = pixels)
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        pixels.forEachIndexed { index, pixel ->
            // The fixture is white. Any non-white pixel belongs to the rendered glyph or its
            // antialiasing, including low-alpha frames during fade-in/out.
            if (AndroidColor.red(pixel) < 254 || AndroidColor.green(pixel) < 254 || AndroidColor.blue(pixel) < 254) {
                val x = index % width
                val y = index / width
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x)
                bottom = maxOf(bottom, y)
            }
        }
        assertTrue("Expected non-white pixels in native canvas capture", right >= left && bottom >= top)
        return PixelBounds(left, top, right, bottom)
    }

    private fun assertSolidBulb(render: RenderedHandle) {
        val radiusOnScreen = 12f * render.density
        val center = selectionHandlePathPoint(
            render.anchorInRoot, render.outwardX * radiusOnScreen * 0.45f,
            radiusOnScreen * 1.15f, render.rotation,
        )
        val pixel = IntArray(1)
        render.image.readPixels(buffer = pixel, startX = center.x.toInt(), startY = center.y.toInt(), width = 1, height = 1)
        assertTrue("Handle bulb contains a hollow/white center",
            AndroidColor.red(pixel[0]) < 80 && AndroidColor.green(pixel[0]) < 140 && AndroidColor.blue(pixel[0]) > 140)
    }

    private fun darkPixelCount(image: androidx.compose.ui.graphics.ImageBitmap): Int {
        val pixels = IntArray(image.width * image.height)
        image.readPixels(buffer = pixels)
        return pixels.count { AndroidColor.red(it) < 235 && AndroidColor.green(it) < 235 && AndroidColor.blue(it) < 235 }
    }

    private fun assertSameBounds(first: PixelBounds, second: PixelBounds, message: String) {
        assertTrue(message, abs(first.left - second.left) <= 1)
        assertTrue(message, abs(first.top - second.top) <= 1)
        assertTrue(message, abs(first.right - second.right) <= 1)
        assertTrue(message, abs(first.bottom - second.bottom) <= 1)
    }

    private fun assertOffsetClose(expected: Offset, actual: Offset, tolerance: Float, label: String) {
        assertEquals("$label x", expected.x, actual.x, tolerance)
        assertEquals("$label y", expected.y, actual.y, tolerance)
    }
}

private fun Modifier.pointerInputForHandle(
    anchor: Offset,
    hitRadius: Float,
    onDown: (Offset) -> Unit,
    onEffectiveMove: (Offset) -> Unit,
): Modifier = pointerInput(anchor, hitRadius) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if ((down.position - anchor).getDistance() > hitRadius) return@awaitEachGesture
        down.consume()
        onDown(down.position)
        val grabOffset = down.position - anchor
        do {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: break
            if (change.position != change.previousPosition) {
                change.consume()
                onEffectiveMove(change.position - grabOffset)
            }
        } while (event.changes.any { it.pressed })
    }
}
