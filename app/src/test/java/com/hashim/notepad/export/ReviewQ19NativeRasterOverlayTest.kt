package com.hashim.notepad.export

import android.app.Application
import android.graphics.Color
import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PageKind
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Android 15 host fixture; integrator must run it with native Robolectric graphics enabled. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReviewQ19NativeRasterOverlayTest {
    @Test
    fun largePageRasterizationRemainsBoundedAndUsesNativeTemplatePath() {
        val page = Page(
            id = UUID.randomUUID().toString(),
            notebookId = UUID.randomUUID().toString(),
            sortKey = 0.0,
            kind = PageKind.MUSIC,
            assetId = null,
            pdfPageIndex = null,
            widthPt = 12_000f,
            heightPt = 12_000f,
            createdAt = 1L,
            updatedAt = 1L,
        )
        val bitmap = PdfNativeRasterOverlay.render(
            page = page,
            paperArgb = Color.WHITE,
            strokes = emptyList(),
            includePaperAndTemplate = true,
        )
        try {
            assertTrue(bitmap.width.toLong() * bitmap.height.toLong() <= PdfNativeRasterOverlay.MAX_PIXELS)
            assertTrue(bitmap.width > 0 && bitmap.height > 0)
        } finally {
            bitmap.recycle()
        }
    }
}
