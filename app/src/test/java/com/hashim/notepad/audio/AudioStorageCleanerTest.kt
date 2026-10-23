package com.hashim.notepad.audio

import com.hashim.notepad.sync.HttpResponse
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class AudioStorageCleanerTest {
    private val uid = "11111111-1111-4111-8111-111111111111"
    private val recording = "22222222-2222-4222-8222-222222222222"
    private fun response(text: String, code: Int = 200) = HttpResponse(code, text.toByteArray())

    @Test fun pcmUsesLittleEndianWithoutLosingSignedSamples() {
        val buffer = ByteBuffer.allocate(6)
        writePcm16(buffer, shortArrayOf(0x1234, -1, Short.MIN_VALUE), 3)
        assertArrayEquals(byteArrayOf(0x34, 0x12, -1, -1, 0, -128), buffer.array())
    }
    @Test fun longRecordingUsesLeaseThenStorageApiInBoundedBatches() {
        val calls = mutableListOf<String>()
        val names = (0 until 140).map { "$uid/segment-$it" }
        val cleaner = AudioStorageCleaner { method, path, _, body ->
            calls += "$method $path"
            when {
                path.endsWith("audio_housekeeping_page") -> response(JSONArray().put(JSONObject().put("recording_id", recording)).toString())
                path.endsWith("audio_housekeeping_claim") -> response("true")
                path.endsWith("audio_housekeeping_objects") -> response(JSONArray(names.map { JSONObject().put("object_id", it) }).toString())
                method == "DELETE" -> {
                    assertEquals("/storage/v1/object/assets", path)
                    val requested = JSONObject(body!!).getJSONArray("prefixes")
                    assertTrue(requested.length() <= 100)
                    response(JSONArray((0 until requested.length()).map { JSONObject().put("name", requested.getString(it)) }).toString())
                }
                path.endsWith("audio_housekeeping_release") -> response("null")
                else -> error("Unexpected request $method $path")
            }
        }
        val result = cleaner.clean(uid, { "test-token" }, { true })
        assertEquals(140, result.removedObjects)
        assertTrue(result.complete)
        assertEquals(2, calls.count { it.startsWith("DELETE ") })
        assertTrue(calls.first().endsWith("audio_housekeeping_page"))
        assertTrue(calls.last().endsWith("audio_housekeeping_release"))
    }
    @Test fun refusedLeaseNeverDeletesAnObject() {
        var deletes = 0
        val cleaner = AudioStorageCleaner { method, path, _, _ ->
            if (method == "DELETE") deletes++
            response(if (path.endsWith("audio_housekeeping_page")) "[{\"recording_id\":\"$recording\"}]" else "false")
        }
        val result = cleaner.clean(uid, { "token" }, { true })
        assertEquals(0, deletes); assertEquals(1, result.skippedRecordings)
    }
    @Test fun foreignObjectsAreRejectedEvenIfServerResponseIsUnexpected() {
        var deletes = 0
        val cleaner = AudioStorageCleaner { method, path, _, _ ->
            if (method == "DELETE") deletes++
            response(when {
                path.endsWith("audio_housekeeping_page") -> "[{\"recording_id\":\"$recording\"}]"
                path.endsWith("audio_housekeeping_claim") -> "true"
                path.endsWith("audio_housekeeping_objects") -> "[{\"object_id\":\"other-owner/private.m4a\"}]"
                else -> "null"
            })
        }
        val result = cleaner.clean(uid, { "token" }, { true })
        assertEquals(0, deletes); assertFalse(result.complete)
    }
    @Test fun accountChangeBeforeRemovalStopsFurtherRequests() {
        var current = true
        var deletes = 0
        val cleaner = AudioStorageCleaner { method, path, _, _ ->
            if (method == "DELETE") deletes++
            response(when {
                path.endsWith("audio_housekeeping_page") -> "[{\"recording_id\":\"$recording\"}]"
                path.endsWith("audio_housekeeping_claim") -> "true"
                path.endsWith("audio_housekeeping_objects") -> { current = false; "[{\"object_id\":\"$uid/segment\"}]" }
                else -> "null"
            })
        }
        val result = cleaner.clean(uid, { "token" }, { current })
        assertEquals(0, deletes); assertFalse(result.complete)
    }
    @Test fun partialStorageResultIsNotReportedAsComplete() {
        val cleaner = AudioStorageCleaner { method, path, _, _ ->
            response(when {
                path.endsWith("audio_housekeeping_page") -> "[{\"recording_id\":\"$recording\"}]"
                path.endsWith("audio_housekeeping_claim") -> "true"
                path.endsWith("audio_housekeeping_objects") -> "[{\"object_id\":\"$uid/segment\"}]"
                method == "DELETE" -> "[]"
                else -> "null"
            })
        }
        val result = cleaner.clean(uid, { "token" }, { true })
        assertEquals(0, result.removedObjects); assertFalse(result.complete)
    }
}
