package com.hashim.notepad.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PageImagePersistenceTest {
    @Test
    fun insertedAndManipulatedImageGeometrySurvivesRepositoryReload() = runBlocking {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "page-image-round-trip-${UUID.randomUUID()}.db"
        val repository = NotePadRepository(context, databaseName)
        try {
            val notebookId = repository.createNotebook("Image round trip", "#F1E8D8")
            val pageId = repository.addPage(notebookId, PageKind.BLANK)
            val asset = Asset("asset-${UUID.randomUUID()}", "image", "/tmp/image.png", 12L, "sha", null, "image.png")
            val inserted = repository.addPageImage(pageId, asset, 40f, 50f, 180f, 120f)

            val moved = inserted.copy(xPt = 68f, yPt = 74f, wPt = 210f, hPt = 140f)
            repository.savePageImages(pageId, listOf(moved))
            val loaded = repository.pageImages(pageId).first().single()

            assertEquals(moved.id, loaded.id)
            assertEquals(moved.assetId, loaded.assetId)
            assertEquals(moved.xPt, loaded.xPt, 0f)
            assertEquals(moved.yPt, loaded.yPt, 0f)
            assertEquals(moved.wPt, loaded.wPt, 0f)
            assertEquals(moved.hPt, loaded.hPt, 0f)
        } finally {
            repository.helper.close()
            context.deleteDatabase(databaseName)
        }
    }
}
