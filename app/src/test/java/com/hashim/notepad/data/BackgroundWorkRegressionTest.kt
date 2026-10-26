package com.hashim.notepad.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BackgroundWorkRegressionTest {
    @Test fun version20UpgradePreservesPagesAndInstallsOrderedCoverIndexes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "upgrade-${UUID.randomUUID()}.db"
        var repo = NotePadRepository(context, name)
        try {
            val notebook = repo.createNotebook("Before upgrade", null)
            val page = repo.addPage(notebook, PageKind.PDF)
            repo.helper.writableDatabase.apply {
                execSQL("drop index pages_active_order_idx")
                execSQL("drop index pages_active_pdf_idx")
                execSQL("drop table stroke_delete_tombstones")
                version = 20
            }
            repo.helper.close()
            repo = NotePadRepository(context, name)
            assertEquals(page, repo.notebookCover(notebook).first().page?.id)
            assertEquals(NotePadDb.VERSION, repo.helper.readableDatabase.version)
            assertTrue(repo.helper.readableDatabase.rawQuery("pragma table_info(stroke_delete_tombstones)", null).use { c ->
                var hasQuarantine = false
                while (c.moveToNext()) if (c.getString(1) == "quarantined") hasQuarantine = true
                hasQuarantine
            })
            val plan = repo.helper.readableDatabase.rawQuery(
                "explain query plan select id from pages where notebook_id=? and deleted_at is null order by sort_key,id limit 1",
                arrayOf(notebook),
            ).use { c -> buildList { while (c.moveToNext()) add(c.getString(3)) }.joinToString() }
            assertTrue(plan, plan.contains("pages_active_order_idx"))
            assertFalse(plan, plan.contains("TEMP B-TREE"))
        } finally { repo.helper.close(); context.deleteDatabase(name) }
    }

    @Test fun pageObserverEventuallyReceivesLatestChangeDuringBurst() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "observer-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, name)
        try {
            val notebook = repo.createNotebook("Observe", null)
            val page = repo.addPage(notebook, PageKind.LINED)
            val ready = CompletableDeferred<Unit>()
            val observed = async {
                repo.pages(notebook).onEach { ready.complete(Unit) }
                    .first { it.single().bookmarked }
            }
            withTimeout(5000) { ready.await() }
            repeat(50) { repo.renameNotebook(notebook, "Rename $it") }
            repo.setPageBookmarked(page, true)
            assertTrue(withTimeout(5000) { observed.await() }.single().bookmarked)
        } finally { repo.helper.close(); context.deleteDatabase(name) }
    }
}
