package com.hashim.notepad.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * API-29 SQLite regression for the production stroke save path. This deliberately exercises the
 * repository and its installed history trigger rather than a duplicate in-memory SQL model.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = android.app.Application::class)
class Android10StrokeWriteTest {
    private lateinit var context: Context
    private lateinit var repository: NotePadRepository
    private lateinit var databaseName: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        databaseName = "android10-stroke-${UUID.randomUUID()}.db"
        repository = NotePadRepository(context, databaseName)
    }

    @After
    fun tearDown() {
        repository.helper.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun updatePreservesBatchIdentityHistoryChildRevisionAndAtomicOutbox() = runBlocking {
        val page = repository.addPage(repository.createNotebook("Android 10 strokes", null), PageKind.BLANK)
        val first = byteArrayOf(1, 2, 3)
        val second = byteArrayOf(8, 9, 10, 11)

        assertEquals(1, repository.saveStrokes(page, first, strokeCount = 3).revision)
        val originalId = repository.helper.readableDatabase.rawQuery(
            "select id from stroke_batches where page_id = ? and layer = 0",
            arrayOf(page),
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getString(0)
        }

        // A page child is intentionally present while the stroke row is replaced.
        repository.saveRecognition(page, "ink", "en", "child-survives")
        repository.helper.writableDatabase.delete("outbox", null, null)

        val result = repository.saveStrokes(page, second, strokeCount = 4)
        assertEquals(2, result.revision)

        repository.helper.readableDatabase.rawQuery(
            "select id, revision, stroke_count, data from stroke_batches where page_id = ? and layer = 0",
            arrayOf(page),
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("the update must preserve the existing row identity", originalId, cursor.getString(0))
            assertEquals(2, cursor.getInt(1))
            assertEquals(4, cursor.getInt(2))
            assertArrayEquals(second, cursor.getBlob(3))
        }

        val history = InkHistoryStore(repository).revisions(page, 20)
        assertTrue("the trigger must retain the displaced batch", history.any {
            it.source == "local-replacement" && it.revision == 1 && it.data.contentEquals(first)
        })
        assertEquals(
            "the page child must survive the in-place stroke update",
            1,
            repository.helper.readableDatabase.rawQuery(
                "select count(*) from recognition where page_id = ? and source = 'ink' and text = ?",
                arrayOf(page, "child-survives"),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getInt(0)
            },
        )

        val outbox = repository.helper.readableDatabase.rawQuery(
            "select table_name || '/' || row_id from outbox order by table_name, row_id",
            null,
        ).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
        assertEquals(setOf("pages/$page", "stroke_batches/$page"), outbox)
    }
}
