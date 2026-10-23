package com.hashim.notepad.sync

import android.content.Context
import android.database.DatabaseUtils
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.WorkManagerTestInitHelper
import com.hashim.notepad.data.NotePadDb
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * Regression for the 0.18.2 crash after connecting a sync account: pulled PDF marks were stored with a
 * NULL id, and loading them threw a NullPointerException on every launch.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class PdfMarkSyncTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private val key = Random(3).nextBytes(32)

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotePadRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        context.deleteDatabase("notepad.db")
        repo = NotePadRepository.get(context)
    }

    private fun engine() = SyncEngine(context, repo, AuthManager(context)) { key }

    /** Same shape PostgREST returns for a live pdf_marks row (quads as JSON text, bytea as \x hex). */
    private fun remoteMark(id: String, notebook: String, page: String, updatedAt: String = "2026-10-20T10:00:00.123456+00:00") =
        JSONObject().apply {
            put("id", id); put("notebook_id", notebook); put("page_id", page)
            put("kind", "highlight"); put("color_argb", 0x66FFD54F)
            put("quads", "[0.1,0.2,0.3,0.2,0.3,0.25,0.1,0.25]")
            put("char_start", JSONObject.NULL); put("char_end", JSONObject.NULL)
            put("text_enc", SyncEngine.hex(Crypto.encryptText(key, "ATP synthase")))
            put("note_enc", JSONObject.NULL)
            put("created_at", "2026-10-20T10:00:00.123456+00:00"); put("updated_at", updatedAt)
            put("deleted", false)
        }

    @Test fun pulledMarkKeepsItsIdAndLoads() = runBlocking {
        val notebook = repo.createNotebook("Paper", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        engine().applyRemote("pdf_marks", remoteMark("mark-1", notebook, page), key, "token")

        val marks = repo.pdfMarks(notebook).first()
        assertEquals(listOf("mark-1"), marks.map { it.id })
        assertEquals("ATP synthase", marks.single().text)

        // A newer copy of the same mark must replace it, not add a second row.
        engine().applyRemote("pdf_marks", remoteMark("mark-1", notebook, page, "2026-10-21T10:00:00Z"), key, "token")
        assertEquals(1L, DatabaseUtils.queryNumEntries(repo.helper.readableDatabase, "pdf_marks"))
    }

    @Test fun brokenRowsFromOlderBuildsAreSkippedThenRepaired() = runBlocking {
        val notebook = repo.createNotebook("Paper", null)
        val page = repo.addPage(notebook, PageKind.BLANK)
        val db = repo.helper.writableDatabase
        db.execSQL(
            "insert into pdf_marks(id, notebook_id, page_id, kind, color_argb, quads, text, created_at, updated_at) " +
                "values (null, ?, ?, 'highlight', 0, '[0,0,1,0,1,1,0,1]', '', 1, 1)",
            arrayOf(notebook, page),
        )
        engine().setMeta("pull.pdf_marks", "{\"updated_at\":\"2026-10-20T10:00:00Z\",\"id\":\"x\"}")

        // Loading no longer crashes on the broken row.
        assertTrue(repo.pdfMarks(notebook).first().isEmpty())

        // The open-time repair removes it and rewinds the cursor so the server copy is pulled again.
        assertEquals(1, NotePadDb.repairSyncedRows(db))
        assertEquals(0L, DatabaseUtils.queryNumEntries(db, "pdf_marks"))
        assertNull(engine().meta("pull.pdf_marks"))
        assertEquals(0, NotePadDb.repairSyncedRows(db))
    }
}
