package com.hashim.notepad.pdf

import android.graphics.Bitmap
import android.util.LruCache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Increment when the native PDF raster contract changes and old pixels are no longer equivalent. */
const val PDFIUM_RENDER_REVISION: Int = 1

/** Identity of one decoded PDF rendition. Width is the requested pixel width, not display dp. */
data class PdfBitmapKey(
    val assetId: String,
    val pageIndex: Int,
    val widthPx: Int,
    val sourceRevision: String = "",
    val nativeRevision: Int = PDFIUM_RENDER_REVISION,
)

/** Identity of a composed page preview, including the PDF source when the page has one. */
data class PdfCompositeKey(
    val pageId: String,
    val pageUpdatedAt: Long,
    val widthPx: Int,
    val paperArgb: Int,
    val lineArgb: Int,
    val marksHash: Int,
    val sourceRevision: String = "",
    val nativeRevision: Int = 0,
)

/**
 * Bounded decoded-page cache. A larger rendition can satisfy a smaller request, but a smaller
 * rendition is never returned for a larger request when a sharper variant is already cached.
 * Source and renderer revisions are part of every selection, not only exact lookup.
 */
class PdfBitmapCache(maxBytes: Int = DEFAULT_MAX_BYTES) {
    private val cache = object : LruCache<PdfBitmapKey, Bitmap>((maxBytes / 1024).coerceAtLeast(1)) {
        override fun sizeOf(key: PdfBitmapKey, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    fun getExact(key: PdfBitmapKey): Bitmap? = synchronized(cache) { cache.get(key) }

    fun getBest(
        assetId: String,
        pageIndex: Int,
        requestedWidthPx: Int,
        sourceRevision: String = "",
        nativeRevision: Int = PDFIUM_RENDER_REVISION,
    ): Bitmap? = synchronized(cache) {
        val requested = requestedWidthPx.coerceAtLeast(1)
        cache.snapshot().entries
            .asSequence()
            .filter {
                it.key.assetId == assetId &&
                    it.key.pageIndex == pageIndex &&
                    it.key.sourceRevision == sourceRevision &&
                    it.key.nativeRevision == nativeRevision
            }
            .map { it.key.widthPx to it.value }
            .minWithOrNull(
                compareBy<Pair<Int, Bitmap>> { (width, _) -> if (width >= requested) 0 else 1 }
                    .thenBy { (width, _) -> if (width >= requested) width else -width },
            )
            ?.second
    }

    fun getBestAtLeast(
        assetId: String,
        pageIndex: Int,
        requestedWidthPx: Int,
        sourceRevision: String = "",
        nativeRevision: Int = PDFIUM_RENDER_REVISION,
    ): Bitmap? = synchronized(cache) {
        val requested = requestedWidthPx.coerceAtLeast(1)
        cache.snapshot().entries
            .asSequence()
            .filter {
                it.key.assetId == assetId &&
                    it.key.pageIndex == pageIndex &&
                    it.key.widthPx >= requested &&
                    it.key.sourceRevision == sourceRevision &&
                    it.key.nativeRevision == nativeRevision
            }
            .minByOrNull { it.key.widthPx }
            ?.value
    }

    fun put(key: PdfBitmapKey, bitmap: Bitmap): Bitmap = synchronized(cache) {
        cache.put(key, bitmap)
        bitmap
    }

    fun clear() = synchronized(cache) { cache.evictAll() }

    /**
     * Drop decoded pixels under Android memory pressure while retaining the declared 48 MiB
     * steady-state budget. Cache keys remain source-aware after a trim; a later request decodes
     * the same revision rather than falling back to an unversioned entry.
     */
    fun trimMemory(level: Int) = synchronized(cache) {
        val targetKb = if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) 0
        else (cache.maxSize() / 2).coerceAtLeast(1)
        cache.trimToSize(targetKb)
    }

    internal fun sizeBytes(): Int = synchronized(cache) { cache.size() * 1024 }

    companion object {
        const val DEFAULT_MAX_BYTES: Int = 48 * 1024 * 1024
    }
}

/** Shared page-rendition cache used by reader and thumbnail requests. */
object PdfRenderBitmapCache {
    val memory = PdfBitmapCache()
}

/**
 * Coalesces only identical source-aware render requests. A completion for an old source revision
 * can never satisfy a request for a newer revision because the full [PdfBitmapKey] is the map key.
 */
internal class PdfRenderFlightRegistry {
    private val inFlight = ConcurrentHashMap<PdfBitmapKey, CompletableDeferred<Bitmap?>>()

    suspend fun load(key: PdfBitmapKey, block: suspend () -> Bitmap?): Bitmap? {
        val mine = CompletableDeferred<Bitmap?>()
        val existing = inFlight.putIfAbsent(key, mine)
        if (existing != null) return existing.await()
        return try {
            block().also(mine::complete)
        } catch (error: Throwable) {
            mine.completeExceptionally(error)
            throw error
        } finally {
            inFlight.remove(key, mine)
        }
    }
}

/** Bounded ordering for the requests made when scrolling settles. */
enum class PdfRenderPriority { VISIBLE, PREFETCH }

/** Visible pages stay at reading resolution even while the viewport is moving. */
internal fun pdfRenderScaleForPriority(priority: PdfRenderPriority, zoom: Float): Float =
    when (priority) {
        PdfRenderPriority.VISIBLE -> zoom.coerceIn(1f, 4f)
        // Neighbors are a bounded warm-up; the visible request is always scheduled first.
        PdfRenderPriority.PREFETCH -> 0.5f
    }

data class PdfRenderRequest(val pageIndex: Int, val priority: PdfRenderPriority)

internal fun pdfRenderRequestPlan(
    pageCount: Int,
    currentIndex: Int,
    visibleIndices: Set<Int>,
    maxPrefetchPages: Int = 2,
): List<PdfRenderRequest> {
    if (pageCount <= 0) return emptyList()
    val validVisible = visibleIndices.filter { it in 0 until pageCount }.distinct()
    val center = currentIndex.coerceIn(0, pageCount - 1)
    val visible = validVisible.sortedWith(compareBy<Int> { kotlin.math.abs(it - center) }.thenBy { it })
    val visibleSet = visible.toSet()
    val prefetch = if (maxPrefetchPages <= 0) emptyList() else {
        (1..pageCount)
            .asSequence()
            .flatMap { distance -> sequenceOf(center - distance, center + distance) }
            .filter { it in 0 until pageCount && it !in visibleSet }
            .distinct()
            .take(maxPrefetchPages)
            .toList()
    }
    return visible.map { PdfRenderRequest(it, PdfRenderPriority.VISIBLE) } +
        prefetch.map { PdfRenderRequest(it, PdfRenderPriority.PREFETCH) }
}

internal fun shouldReplacePdfBitmap(current: Bitmap?, candidate: Bitmap?): Boolean =
    candidate != null && (current == null || candidate.width >= current.width)

/**
 * Serializes PDFium raster work and bounds low-priority requests. Visible requests wait; bounded
 * prefetch requests may be skipped when the renderer already has enough work queued.
 */
class PdfRenderScheduler(
    private val maxQueued: Int = 6,
) {
    private val permit = Semaphore(1)
    private val queued = AtomicInteger(0)

    suspend fun <T> run(
        priority: PdfRenderPriority,
        block: suspend () -> T,
    ): T? {
        if (priority == PdfRenderPriority.PREFETCH && queued.get() >= maxQueued) return null
        queued.incrementAndGet()
        return try {
            permit.withPermit { block() }
        } finally {
            queued.decrementAndGet()
        }
    }
}
