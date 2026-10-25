package com.hashim.notepad.pdf

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfRenderCacheTest {
    @Test
    fun requestPlanKeepsVisiblePagesFirstAndBoundsNeighbors() {
        val plan = pdfRenderRequestPlan(
            pageCount = 20,
            currentIndex = 8,
            visibleIndices = setOf(8, 9, 7),
            maxPrefetchPages = 2,
        )

        assertEquals(listOf(8, 7, 9, 6, 10), plan.map { it.pageIndex })
        assertTrue(plan.take(3).all { it.priority == PdfRenderPriority.VISIBLE })
        assertTrue(plan.drop(3).all { it.priority == PdfRenderPriority.PREFETCH })
    }

    @Test
    fun requestPlanDropsInvalidVisibleIndicesAndDoesNotGrowForLargeDocuments() {
        val plan = pdfRenderRequestPlan(
            pageCount = 100_000,
            currentIndex = 50_000,
            visibleIndices = setOf(-1, 50_000, 100_000),
            maxPrefetchPages = 2,
        )

        assertEquals(listOf(50_000, 49_999, 50_001), plan.map { it.pageIndex })
        assertEquals(3, plan.size)
    }

    @Test
    fun visibleRenderRequestsStaySharpDuringMovementWhilePrefetchRemainsBounded() {
        assertEquals(1f, pdfRenderScaleForPriority(PdfRenderPriority.VISIBLE, 1f), 0f)
        assertEquals(2.75f, pdfRenderScaleForPriority(PdfRenderPriority.VISIBLE, 2.75f), 0f)
        assertEquals(1f, pdfRenderScaleForPriority(PdfRenderPriority.VISIBLE, 0.25f), 0f)
        assertEquals(0.5f, pdfRenderScaleForPriority(PdfRenderPriority.PREFETCH, 3f), 0f)
    }

    @Test
    fun lateLowerVariantCannotReplaceSharpVisibleContent() {
        val sharp = Bitmap.createBitmap(1600, 1600, Bitmap.Config.ARGB_8888)
        val lateLowerVariant = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)

        assertFalse(shouldReplacePdfBitmap(sharp, lateLowerVariant))
    }

    @Test
    fun cacheChoosesSharperVariantForSmallerRequestWithoutHidingSharpVariant() {
        val cache = PdfBitmapCache(maxBytes = 16 * 1024 * 1024)
        val low = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        val sharp = Bitmap.createBitmap(1200, 1200, Bitmap.Config.ARGB_8888)
        cache.put(PdfBitmapKey("asset", 2, 400), low)
        cache.put(PdfBitmapKey("asset", 2, 1200), sharp)

        assertSame(sharp, cache.getBest("asset", 2, 800))
        assertSame(sharp, cache.getBest("asset", 2, 1600))
        assertSame(sharp, cache.getBestAtLeast("asset", 2, 800))
        assertNull(cache.getBestAtLeast("asset", 2, 1600))
        assertTrue(shouldReplacePdfBitmap(low, sharp))
        assertFalse(shouldReplacePdfBitmap(sharp, low))
    }

    @Test
    fun changedSourceAndNativeRevisionCannotReuseWarmPixels() {
        val cache = PdfBitmapCache(maxBytes = 16 * 1024 * 1024)
        val old = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val fresh = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val oldKey = PdfBitmapKey("same-id", 0, 800, "old-sha", 1)
        val freshKey = PdfBitmapKey("same-id", 0, 800, "new-sha", 1)
        cache.put(oldKey, old)
        cache.put(freshKey, fresh)

        assertSame(old, cache.getBest("same-id", 0, 800, "old-sha", 1))
        assertSame(fresh, cache.getBest("same-id", 0, 800, "new-sha", 1))
        assertNull(cache.getBest("same-id", 0, 800, "old-sha", 2))
        assertNull(cache.getBestAtLeast("same-id", 0, 800, "missing-sha", 1))
    }

    @Test
    fun compositeSourceRevisionChangesWithoutDroppingOverlayIdentity() {
        val old = PdfCompositeKey("page", 44L, 800, 0xFFFFFFFF.toInt(), 0, 17, "old-sha", 1)
        val fresh = old.copy(sourceRevision = "new-sha")

        assertFalse(old == fresh)
        assertEquals(old.pageId, fresh.pageId)
        assertEquals(old.pageUpdatedAt, fresh.pageUpdatedAt)
        assertEquals(old.marksHash, fresh.marksHash)
    }

    @Test
    fun olderInFlightCompletionCannotSatisfyNewSourceRequest() = runBlocking {
        val registry = PdfRenderFlightRegistry()
        val oldKey = PdfBitmapKey("same-id", 0, 800, "old-sha", 1)
        val freshKey = PdfBitmapKey("same-id", 0, 800, "new-sha", 1)
        val oldStarted = CompletableDeferred<Unit>()
        val releaseOld = CompletableDeferred<Unit>()
        val oldBitmap = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        val freshBitmap = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)

        val oldRequest = async {
            registry.load(oldKey) {
                oldStarted.complete(Unit)
                releaseOld.await()
                oldBitmap
            }
        }
        oldStarted.await()
        val newResult = registry.load(freshKey) { freshBitmap }
        assertSame(freshBitmap, newResult)

        releaseOld.complete(Unit)
        assertSame(oldBitmap, oldRequest.await())
    }

    @Test
    fun schedulerCanDropPrefetchButNeverDropsVisibleWork() = runBlocking {
        val scheduler = PdfRenderScheduler(maxQueued = 0)

        assertNull(scheduler.run(PdfRenderPriority.PREFETCH) { 1 })
        assertEquals(2, scheduler.run(PdfRenderPriority.VISIBLE) { 2 })
    }
}
