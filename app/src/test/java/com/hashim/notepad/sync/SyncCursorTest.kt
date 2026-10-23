package com.hashim.notepad.sync

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncCursorTest {
    @Test
    fun preservesHighPrecisionServerTimestampAndCompositeId() {
        val cursor = SyncCursor("2026-10-22T19:08:13.123456789+00:00", "row-501")
        val decoded = SyncCursorCodec.decode(SyncCursorCodec.encode(cursor))

        assertEquals(cursor, decoded)
    }

    @Test
    fun legacyTimestampUsesGteAndCanSeedCompositeBoundary() {
        val timestamp = "2026-10-22T19:08:13.123456789Z"
        val legacy = SyncCursorCodec.decode(timestamp)

        assertEquals(timestamp, legacy.updatedAt)
        assertEquals(null, legacy.id)
        assertEquals("updated_at=gte.2026-10-22T19%3A08%3A13.123456789Z", SyncCursorCodec.postgrestWhere(legacy))
        assertEquals(
            "or=(updated_at.gt.2026-10-22T19%3A08%3A13.123456789Z,and(updated_at.eq.2026-10-22T19%3A08%3A13.123456789Z,id.gt.row-500))",
            SyncCursorCodec.postgrestWhere(SyncCursor(timestamp, "row-500")),
        )
    }

    @Test
    fun continuesAfterThe500thOf501EqualTimestampRows() {
        val timestamp = "2026-10-22T19:08:13.123456789Z"
        val ids = (1..501).map { "row-%03d".format(it) }
        val nextPage = SyncCursorCodec.postgrestWhere(SyncCursor(timestamp, ids[499]))

        assertTrue(nextPage.contains("updated_at.gt."))
        assertTrue(nextPage.contains("id.gt.row-500"))
        assertFalse(nextPage.contains("updated_at=gte."))
        assertTrue(ids[500] > ids[499])
    }

    @Test
    fun compositeQueryEscapesTimestampAndIdValues() {
        val query = SyncCursorCodec.postgrestWhere(SyncCursor("2026-10-22T19:08:13.123456+00:00", "id,with space"))

        assertTrue(query.contains("%3A"))
        assertTrue(query.contains("%2B00%3A00"))
        assertTrue(query.contains("id%2Cwith+space"))
        assertFalse(query.contains("id,with space"))
        assertEquals(
            "or=(updated_at.gt.2026-10-22T19:08:13.123456+00:00,and(updated_at.eq.2026-10-22T19:08:13.123456+00:00,id.gt.id,with space))",
            URLDecoder.decode(query, StandardCharsets.UTF_8.name()),
        )
    }

    @Test
    fun validCiphertextDecryptsButTamperingFails() {
        val key = ByteArray(32) { it.toByte() }
        val ciphertext = Crypto.encryptText(key, "protected text")
        assertEquals("protected text", Crypto.decryptText(key, ciphertext))

        ciphertext[ciphertext.lastIndex] = (ciphertext.last().toInt() xor 1).toByte()
        assertThrows { Crypto.decryptText(key, ciphertext) }
    }

    private inline fun assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            return
        }
        throw AssertionError("expected decrypt failure")
    }
}
