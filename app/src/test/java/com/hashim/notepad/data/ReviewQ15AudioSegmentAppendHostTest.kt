package com.hashim.notepad.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReviewQ15AudioSegmentAppendHostTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun ReviewQ15_duplicateSegmentIsIdempotentAndDoesNotRequeueOrTouchUpdatedAt() = runBlocking {
        val databaseName = "review-q15-idempotent-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        val notebookId = repo.createNotebook("Q15 duplicate", null)
        val recordingId = UUID.randomUUID().toString()
        val unchangedAt = 7_000_000_000_000L
        try {
            repo.createAudioRecording(recordingId, notebookId, "Q15 duplicate", startedAt = 0L)
            repo.helper.writableDatabase.execSQL("delete from outbox")
            repo.helper.writableDatabase.execSQL(
                "update recordings set updated_at = ? where id = ?",
                arrayOf<Any?>(1_000L, recordingId),
            )

            repo.appendAudioSegment(recordingId, "segment-a.m4a", 1_000L)
            val first = recordingState(repo, recordingId)
            assertEquals(listOf("segment-a.m4a"), first.segments)
            assertEquals(1_000L, first.durationMs)
            assertTrue("new segment must advance updated_at", first.updatedAt > 1_000L)
            assertEquals(1, pendingRecordingOutboxRows(repo, recordingId))

            // Simulate the first write being acknowledged before a duplicate delivery arrives.
            repo.helper.writableDatabase.execSQL("delete from outbox")
            repo.helper.writableDatabase.execSQL(
                "update recordings set updated_at = ? where id = ?",
                arrayOf<Any?>(unchangedAt, recordingId),
            )
            repo.appendAudioSegment(recordingId, "segment-a.m4a", 99_999L)

            val duplicate = recordingState(repo, recordingId)
            assertEquals(listOf("segment-a.m4a"), duplicate.segments)
            assertEquals(1_000L, duplicate.durationMs)
            assertEquals(unchangedAt, duplicate.updatedAt)
            assertEquals(0, pendingRecordingOutboxRows(repo, recordingId))
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun ReviewQ15_concurrentDistinctSegmentsCommitOnceAndSumDurations() = runBlocking {
        val databaseName = "review-q15-concurrent-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        val notebookId = repo.createNotebook("Q15 concurrent", null)
        val recordingId = UUID.randomUUID().toString()
        try {
            repo.createAudioRecording(recordingId, notebookId, "Q15 concurrent", startedAt = 0L)
            repo.helper.writableDatabase.execSQL("delete from outbox")

            coroutineScope {
                listOf(
                    "segment-1.m4a" to 1_200L,
                    "segment-2.m4a" to 800L,
                ).map { (path, duration) ->
                    async { repo.appendAudioSegment(recordingId, path, duration) }
                }.awaitAll()
            }

            val result = recordingState(repo, recordingId)
            assertEquals(setOf("segment-1.m4a", "segment-2.m4a"), result.segments.toSet())
            assertEquals(2_000L, result.durationMs)
            assertEquals(1, pendingRecordingOutboxRows(repo, recordingId))
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun ReviewQ15_negativeDurationIsZeroAndPositiveOverflowSaturates() = runBlocking {
        val databaseName = "review-q15-duration-bounds-${UUID.randomUUID()}.db"
        val repo = NotePadRepository(context, databaseName)
        val notebookId = repo.createNotebook("Q15 duration bounds", null)
        val recordingId = UUID.randomUUID().toString()
        try {
            repo.createAudioRecording(recordingId, notebookId, "Q15 duration bounds", startedAt = 0L)
            repo.appendAudioSegment(recordingId, "negative.m4a", -50L)
            val negative = recordingState(repo, recordingId)
            assertEquals(listOf("negative.m4a"), negative.segments)
            assertEquals(0L, negative.durationMs)

            repo.helper.writableDatabase.execSQL(
                "update recordings set segments = ?, duration_ms = ? where id = ?",
                arrayOf<Any?>(JSONArray(listOf("negative.m4a")).toString(), Long.MAX_VALUE - 5L, recordingId),
            )
            repo.appendAudioSegment(recordingId, "overflow.m4a", 99L)

            val overflow = recordingState(repo, recordingId)
            assertEquals(listOf("negative.m4a", "overflow.m4a"), overflow.segments)
            assertEquals(Long.MAX_VALUE, overflow.durationMs)
        } finally {
            repo.helper.close()
            context.deleteDatabase(databaseName)
        }
    }

    private data class RecordingState(
        val segments: List<String>,
        val durationMs: Long,
        val updatedAt: Long,
    )

    private fun recordingState(repo: NotePadRepository, recordingId: String): RecordingState =
        repo.helper.readableDatabase.rawQuery(
            "select segments, duration_ms, updated_at from recordings where id = ?",
            arrayOf(recordingId),
        ).use { cursor ->
            check(cursor.moveToFirst()) { "recording disappeared: $recordingId" }
            val json = JSONArray(cursor.getString(0))
            RecordingState(
                segments = List(json.length()) { json.getString(it) },
                durationMs = cursor.getLong(1),
                updatedAt = cursor.getLong(2),
            )
        }

    private fun pendingRecordingOutboxRows(repo: NotePadRepository, recordingId: String): Int =
        repo.helper.readableDatabase.rawQuery(
            "select count(*) from outbox where table_name = 'recordings' and row_id = ?",
            arrayOf(recordingId),
        ).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0)
        }
}
