package com.hashim.notepad.review

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.data.OcrWord
import com.hashim.notepad.pdf.PdfAnnotations
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.DeflaterOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Audit2ResourceRegressionTest {
    private fun stream(bytes: ByteArray): String {
        val encoded = ByteArrayOutputStream()
        DeflaterOutputStream(encoded).use { it.write(bytes) }
        return "<< /Filter /FlateDecode >>\nstream\n" + encoded.toByteArray().toString(Charsets.ISO_8859_1) + "\nendstream"
    }

    @Test fun compressedObjectCannotExceedItsExpandedBudget() {
        assertNull(PdfAnnotations.inflateStream(stream(ByteArray(4096)), maxExpandedBytes = 1024))
    }

    @Test fun ordinaryCompressedObjectRetainsItsBytes() {
        val bytes = "ordinary annotation contents".toByteArray()
        assertArrayEquals(bytes, PdfAnnotations.inflateStream(stream(bytes), maxExpandedBytes = 1024))
    }

    @Test fun partialExportDoesNotRetainUnselectedInkOrOcr() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = NotePadRepository(context, "export-budget-${UUID.randomUUID()}.db")
        try {
            val n = repo.createNotebook("Large notebook", null)
            val first = repo.addPage(n, PageKind.BLANK)
            val other = repo.addPage(n, PageKind.BLANK)
            repo.saveStrokes(first, byteArrayOf(1), 1)
            repo.saveStrokes(other, ByteArray(512 * 1024), 100)
            repo.replaceOcrWords(other, listOf(OcrWord(other, 0, "unselected", 1f, 1f, 80f, 20f, 90f)), "en")
            val snapshot = repo.pdfExportSnapshot(n, 0..0)
            assertEquals(2, snapshot.pages.size) // metadata still validates the original range
            assertArrayEquals(byteArrayOf(1), snapshot.pages.first().strokeData)
            assertNull(snapshot.pages.last().strokeData)
            assertTrue(snapshot.pages.last().ocrWords.isEmpty())
        } finally { repo.helper.close() }
    }

}
