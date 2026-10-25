package com.hashim.notepad.pdf

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PdfTextRevisionCacheTest {
    @Test fun sameAssetIdNewShaLoadsNewTextAndGeometryInMemoryAndAfterReopen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val id = "revision-${UUID.randomUUID()}"
        val old = PdfGeometryText.order("old revision", emptyList())
        val fresh = PdfGeometryText.order("new source revision", emptyList())
        PdfTextCache.clearStaleCacheVersions(context)
        assertEquals(old, PdfTextCache.getOrLoad(context, id, 0, "old-sha") { old })
        assertEquals(fresh, PdfTextCache.getOrLoad(context, id, 0, "new-sha") { fresh })
        assertNotEquals(PdfTextCache.memoryCacheKey(id, 0, "old-sha"), PdfTextCache.memoryCacheKey(id, 0, "new-sha"))
        PdfTextCache.clearStaleCacheVersions(context)
        assertEquals(fresh, PdfTextCache.getOrLoad(context, id, 0, "new-sha") { throw AssertionError("Expected revision-specific disk cache") })
        assertEquals(old, PdfTextCache.getOrLoad(context, id, 0, "old-sha") { throw AssertionError("Revisions must remain isolated") })
    }

    @Test fun nativeSourceKeyChangesEvenWhenFilePathLengthAndTimestampDoNot() {
        val file = File("same-asset.pdf")
        assertNotEquals(PdfSourceCache.sourceKey(file, null, "old-sha"), PdfSourceCache.sourceKey(file, null, "new-sha"))
        assertEquals(PdfSourceCache.sourceKey(file, null, "new-sha"), PdfSourceCache.sourceKey(file, null, "new-sha"))
    }
}
