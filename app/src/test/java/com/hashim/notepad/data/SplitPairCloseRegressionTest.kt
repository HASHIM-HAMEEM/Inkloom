package com.hashim.notepad.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.WorkManagerTestInitHelper
import com.hashim.notepad.export.BundleCodec
import com.hashim.notepad.sync.AuthManager
import com.hashim.notepad.sync.SyncEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class SplitPairCloseRegressionTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private val key = ByteArray(32) { 7 }
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotePadRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        context.deleteDatabase("notepad.db")
        repo = NotePadRepository.get(context)
    }
    private suspend fun book(title: String): String = repo.createNotebook(title, null).also { repo.addPage(it, PageKind.BLANK) }
    private fun engine() = SyncEngine(context, repo, AuthManager(context)) { key }
    @Test fun closingEitherPartnerPersistsAndDoesNotDeleteDocuments() = runBlocking<Unit> {
        val left = book("Left"); val right = book("Right")
        repo.saveSplitPair(left, right)
        val before = repo.pages(left).first().map { it.id } + repo.pages(right).first().map { it.id }
        repo.closeSplitPair(right)
        assertNull(repo.splitPair(left)); assertNull(repo.splitPair(right))
        assertEquals(before, repo.pages(left).first().map { it.id } + repo.pages(right).first().map { it.id })
        repo.helper.close()
        NotePadRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        repo = NotePadRepository.get(context)
        assertNull(repo.splitPair(left)); assertNull(repo.splitPair(right))
        assertEquals(2, repo.notebooks().first().size)
    }
    @Test fun explicitlyAddingAgainCreatesANewActiveRelationship() = runBlocking<Unit> {
        val left = book("Left"); val right = book("Right")
        val old = repo.saveSplitPair(left, right)
        repo.closeSplitPair(left)
        val current = repo.saveSplitPair(left, right)
        assertNotEquals(old.id, current.id)
        assertEquals(current.id, repo.splitPair(left)?.id)
        assertEquals(current.id, repo.splitPair(right)?.id)
    }
    @Test fun closeQueuesARealCloudDeletionAndLateDividerWritesCannotReviveIt() = runBlocking<Unit> {
        val left = book("Left"); val right = book("Right")
        val pair = repo.saveSplitPair(left, right)
        repo.closeSplitPair(left)
        repo.updateSplitPair(pair.id, 0.67f, true)
        val db = repo.helper.readableDatabase
        val row = db.rawQuery("select deleted, updated_at from split_pairs where id = ?", arrayOf(pair.id)).use { c ->
            assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0))
            mapOf("id" to pair.id, "left_notebook_id" to left, "right_notebook_id" to right,
                "divider_ratio" to 0.5f, "swapped" to 0, "deleted" to c.getInt(0), "updated_at" to c.getLong(1))
        }
        assertTrue(engine().encodeRow("split_pairs", row, "owner", key, "token").getBoolean("deleted"))
        db.rawQuery("select row_id from outbox where table_name = 'split_pairs' and row_id = ?", arrayOf(pair.id)).use { assertTrue(it.moveToFirst()) }
        assertNull(repo.splitPair(left))
    }
    @Test fun oldRemotePairCannotRestoreALocallyClosedSplit() = runBlocking<Unit> {
        val left = book("Left"); val right = book("Right")
        val pair = repo.saveSplitPair(left, right)
        repo.closeSplitPair(left)
        val remote = JSONObject().put("id", pair.id).put("left_notebook_id", left).put("right_notebook_id", right)
            .put("divider_ratio", 0.5).put("swapped", false).put("deleted", false).put("updated_at", "2020-01-01T00:00:00Z")
        assertFalse(engine().applyRemote("split_pairs", remote, key, "token"))
        assertNull(repo.splitPair(left))
    }
    @Test fun replacingAPartnerTombstonesOldPairWithoutDeletingAnyNotebook() = runBlocking<Unit> {
        val left = book("Left"); val right = book("Right"); val third = book("Third")
        val old = repo.saveSplitPair(left, right)
        val current = repo.saveSplitPair(left, third)
        assertNull(repo.splitPair(right))
        assertEquals(current.id, repo.splitPair(left)?.id)
        repo.helper.readableDatabase.rawQuery("select deleted from split_pairs where id = ?", arrayOf(old.id)).use { c -> assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)) }
        assertEquals(3, repo.notebooks().first().size)
    }
    @Test fun backingUpAfterCloseDoesNotRebundleTheDismissedPartner() = runBlocking<Unit> {
        val left = book("Left"); val right = book("Right")
        repo.saveSplitPair(left, right); repo.closeSplitPair(left)
        val output = ByteArrayOutputStream()
        BundleCodec(context, repo).export(left, output)
        val manifest = ZipInputStream(output.toByteArray().inputStream()).use { zip ->
            var found: JSONObject? = null
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "notebook.json") found = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                entry = zip.nextEntry
            }
            requireNotNull(found)
        }
        val tables = manifest.getJSONObject("tables")
        assertEquals(0, tables.getJSONArray("split_pairs").length())
        assertEquals(1, tables.getJSONArray("notebooks").length())
    }
}
