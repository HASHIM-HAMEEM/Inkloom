package com.hashim.notepad.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hashim.notepad.data.InkHistoryStore
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.ui.restoreValidatedInkHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.nio.file.Path
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class InkConflictHistoryTest {
    private lateinit var context: Context
    private lateinit var repo: NotePadRepository
    private lateinit var authSecrets: JceProtectedSecretStore
    private val key = Random(71).nextBytes(32)
    private val fixtureUser = "ink-history-fixture-user"

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("notepad.auth", Context.MODE_PRIVATE).edit().clear().commit()
        authSecrets = JceProtectedSecretStore(
            context.getSharedPreferences("ink-history-captured-protected-session", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
            ByteArray(32) { (it + 67).toByte() },
        )
        authSecrets.write(
            ProtectedSecretNames.AUTH_SESSION,
            JSONObject().put("user_id", fixtureUser).put("email", "ink-history@example.test")
                .put("access_token", "ink-history-token").put("refresh_token", "ink-history-refresh")
                .put("expires_at", System.currentTimeMillis() + 3_600_000)
                .toString().toByteArray(Charsets.UTF_8),
        )
        NotePadRepository::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        context.deleteDatabase("notepad.db")
        repo = NotePadRepository.get(context)
    }

    @Test fun offlineEditsAreRecoverableAndRestoreKeepsNonzeroLayer() = runBlocking {
        val page = repo.addPage(repo.createNotebook("history", null), PageKind.BLANK)
        val store = InkHistoryStore(repo)
        val first = byteArrayOf(1, 2, 3)
        val second = byteArrayOf(7, 8, 9)
        repo.saveStrokes(page, first, 3, layer = 2)
        repo.saveStrokes(page, second, 3, layer = 2)
        val beforeRestore = store.revisions(page)
        assertTrue(beforeRestore.any { it.layer == 2 && it.data.contentEquals(first) })
        val old = beforeRestore.first { it.layer == 2 && it.data.contentEquals(first) }
        store.restore(page, old.id)
        assertArrayEquals(first, repo.loadStrokes(page, layer = 2))
        val afterRestore = store.revisions(page)
        assertTrue(afterRestore.any { it.layer == 2 && it.source == "restore-current" && it.data.contentEquals(second) })
        assertTrue(afterRestore.any { it.layer == 2 && it.source == "restore-result" && it.data.contentEquals(first) })
    }

    @Test fun rejectedCorruptRecoveryVersionLeavesCurrentCheckpointUntouched() = runBlocking {
        val page = repo.addPage(repo.createNotebook("recovery-reject", null), PageKind.BLANK)
        val current = byteArrayOf(9, 8, 7)
        repo.saveStrokes(page, current, strokeCount = 1)
        val db = repo.helper.writableDatabase
        val corruptId = InkHistoryStore.record(
            db = db,
            pageId = page,
            layer = 0,
            revision = 1,
            strokeCount = 1,
            data = byteArrayOf(0x01, 0x02),
            updatedAt = 1L,
            source = "corrupt-fixture",
        )
        val historyCountBefore = db.rawQuery("select count(*) from ink_history where page_id = ?", arrayOf(page)).use {
            it.moveToFirst(); it.getInt(0)
        }

        try {
            restoreValidatedInkHistory(InkHistoryStore(repo), page, corruptId)
            throw AssertionError("corrupt recovery data was accepted")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("corrupted"))
        }

        assertArrayEquals(current, repo.loadStrokes(page))
        val historyCountAfter = db.rawQuery("select count(*) from ink_history where page_id = ?", arrayOf(page)).use {
            it.moveToFirst(); it.getInt(0)
        }
        assertEquals(historyCountBefore, historyCountAfter)
    }

    @Test fun newerRemoteReplacementJournalsLocalVersionBeforeApply() = runBlocking {
        val page = repo.addPage(repo.createNotebook("concurrent", null), PageKind.BLANK)
        val local = byteArrayOf(4, 5)
        val remote = byteArrayOf(6, 7, 8)
        repo.saveStrokes(page, local, 2, layer = 3)
        val remoteRow = JSONObject().apply {
            put("id", "remote-row")
            put("page_id", page)
            put("layer", 3)
            put("revision", 2)
            put("stroke_count", 3)
            put("data_enc", SyncEngine.hex(Crypto.encrypt(key, remote)))
            put("updated_at", "2099-01-01T00:00:00Z")
        }
        val sync = SyncEngine(context, repo, AuthManager(context, authSecrets)) { key }
        acknowledgeAlreadySyncedFixture(sync, repo, fixtureUser, "stroke_batches", page, serverVersion = 0L)
        sync.applyRemote("stroke_batches", remoteRow, key, "test-token")
        assertArrayEquals(remote, repo.loadStrokes(page, layer = 3))
        assertTrue(InkHistoryStore(repo).revisions(page).any { it.layer == 3 && it.data.contentEquals(local) })
    }

    @Test fun migrationIsAdditiveOwnerScopedAndCursorStable() {
        val path = sequenceOf(
            Path.of("backend/supabase/migrations/0009_ink_history.sql"),
            Path.of("../backend/supabase/migrations/0009_ink_history.sql"),
            Path.of("../../backend/supabase/migrations/0009_ink_history.sql"),
        ).first { Files.isRegularFile(it) }
        val sql = Files.readString(path)
        assertTrue(sql.contains("create table if not exists public.ink_history"))
        assertTrue(sql.contains("alter table public.ink_history enable row level security"))
        assertTrue(sql.contains("auth.uid() = user_id"))
        assertTrue(sql.contains("captured_at desc, id desc"))
        assertTrue(sql.contains("before update or delete on public.stroke_batches"))
        assertTrue(sql.contains("old.data_enc"))
        assertTrue(sql.contains("security definer"))
        assertTrue(sql.contains("set search_path = pg_catalog, public"))
        assertTrue(sql.contains("ink_history_append_only"))
        assertTrue(sql.contains("ink_history is append-only"))
        assertTrue(sql.contains("pg_trigger_depth() > 1"))
        assertTrue(sql.contains("old.page_id is distinct from new.page_id"))
        assertTrue(sql.contains("old.layer is distinct from new.layer"))
        assertTrue(sql.contains("old.user_id is distinct from new.user_id"))
        assertTrue(sql.contains("revoke all on function public.capture_stroke_batch_revision()"))
    }

    @Test fun localHistoryPagingIsKeysetStableAndRemoteRowsAreIdempotent() = runBlocking {
        val page = repo.addPage(repo.createNotebook("paging", null), PageKind.BLANK)
        val db = repo.helper.writableDatabase
        repeat(3) { index ->
            InkHistoryStore.record(db, page, layer = index, revision = 1, strokeCount = 1,
                data = byteArrayOf(index.toByte()), updatedAt = index.toLong(), source = "test", capturedAt = 10_000L)
        }
        val store = InkHistoryStore(repo)
        val first = store.revisionsPage(page, limit = 2)
        assertEquals(2, first.revisions.size)
        assertTrue(first.hasMore)
        val second = store.revisionsPage(page, limit = 2, cursor = first.nextCursor)
        assertEquals(1, second.revisions.size)
        assertTrue(first.revisions.map { it.id }.intersect(second.revisions.map { it.id }.toSet()).isEmpty())
        InkHistoryStore.recordRemote(db, "remote-id", page, layer = 4, revision = 8, strokeCount = 2,
            data = byteArrayOf(8, 9), updatedAt = 12, capturedAt = 12, source = "server-overwrite")
        InkHistoryStore.recordRemote(db, "remote-id", page, layer = 4, revision = 8, strokeCount = 2,
            data = byteArrayOf(8, 9), updatedAt = 12, capturedAt = 12, source = "server-overwrite")
        val count = db.rawQuery("select count(*) from ink_history where id = ?", arrayOf("remote-id")).use { it.moveToFirst(); it.getInt(0) }
        assertEquals(1, count)
        assertEquals(4, store.revisions(page, 20).first { it.id == "remote-id" }.layer)
    }

    @Test fun concurrentLayerReplacementsRetainEveryCommittedPriorVersion() = runBlocking {
        val page = repo.addPage(repo.createNotebook("concurrent-local", null), PageKind.BLANK)
        val snapshots = (0 until 8).map { index -> byteArrayOf(index.toByte(), (index + 10).toByte()) }
        coroutineScope {
            snapshots.map { bytes -> async(Dispatchers.Default) { repo.saveStrokes(page, bytes, bytes.size, layer = 4) } }.awaitAll()
        }

        val history = InkHistoryStore(repo).revisions(page, 50)
        val historicalBytes = history.filter { it.layer == 4 }.map { it.data.toList() }.toSet()
        val current = requireNotNull(repo.loadStrokes(page, layer = 4)).toList()
        // No explicit generation was supplied: simultaneous legacy writers commit in lock
        // acquisition order, not coroutine launch order. Every payload must remain recoverable.
        assertEquals(snapshots.map { it.toList() }.toSet(), historicalBytes + setOf(current))
        assertEquals(snapshots.size - 1, historicalBytes.size)
    }
}
