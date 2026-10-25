package com.hashim.notepad.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hashim.notepad.data.EditorSaveCoordinator
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.data.TextBlock
import com.hashim.notepad.data.awaitEditorSaveBeforeExport
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ReviewQ05PdfBoxNativeOutputInstrumentedTest {
    @Test
    fun nativePdfContainsLatestAggregateTextOnlyAfterSaveGate() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "review-q05-native-export.db"
        val outputName = "review-q05-latest-output"
        context.deleteDatabase(databaseName)
        val repo = NotePadRepository(context, databaseName)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val notebookId = repo.createNotebook("Q05 latest export", null)
            val pageId = repo.addPage(notebookId, PageKind.BLANK, widthPt = 420f, heightPt = 320f)
            val initialId = repo.addTextBlock(pageId, 24f, 48f, 360f, "old durable text", fontSizePt = 18f)
            val initial = repo.textBlocks(pageId).first().single { it.id == initialId }
            val latest = initial.copy(content = "latest after redo")
            val coordinator = EditorSaveCoordinator(scope, { snapshot: List<TextBlock> ->
                check(repo.replacePageTextBlocks(pageId, snapshot))
            }, debounceMillis = 60_000L)
            coordinator.markDirty(listOf(latest))

            val outputResult = awaitEditorSaveBeforeExport(
                flush = { coordinator.flush() },
                export = { PdfBoxExporter(context, repo).exportNotebook(notebookId, outputName) },
            )
            assertTrue("save-gated export should succeed: ${outputResult.exceptionOrNull()}", outputResult.isSuccess)
            val output = outputResult.getOrThrow()
            PDDocument.load(output).use { document ->
                val text = PDFTextStripper().getText(document)
                assertTrue("latest editor text missing from native PDF: $text", text.contains("latest after redo"))
                assertFalse("stale durable text was exported", text.contains("old durable text"))
            }
        } finally {
            scope.cancel()
            repo.helper.close()
            context.deleteDatabase(databaseName)
            File(context.cacheDir, "exports/$outputName.pdf").delete()
            File(context.cacheDir, "exports/$outputName.pdf.part").delete()
        }
    }
}
