package com.hashim.notepad.ink

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StrokeStoreBoundsTest {
    @Test fun rejectsCountBeforeAnyNativeAllocation() {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use {
            it.writeInt(0x4E50494B)
            it.writeInt(1)
            it.writeInt(StrokeStore.MAX_STROKES + 1)
        }
        assertRejected(out.toByteArray())
    }

    @Test fun rejectsNegativeAndDisproportionateInputLength() {
        assertRejected(envelope(strokeCount = 1, inputLength = -1))
        assertRejected(envelope(strokeCount = 1, inputLength = Int.MAX_VALUE))
    }

    @Test fun rejectsNonFiniteBrushScalarsBeforeCreatingBrush() {
        assertRejected(envelope(strokeCount = 1, inputLength = 0, sizeBits = Float.NaN.toRawBits()))
        assertRejected(envelope(strokeCount = 1, inputLength = 0, epsilonBits = Float.POSITIVE_INFINITY.toRawBits()))
    }

    @Test fun rejectsTrailingBytesInsteadOfSilentlyAcceptingCorruption() {
        assertRejected(envelope(strokeCount = 0, inputLength = 0) + byteArrayOf(7))
    }

    private fun assertRejected(bytes: ByteArray) {
        try {
            StrokeStore.decode(bytes)
            fail("malformed stroke envelope was accepted")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().isNotBlank())
        }
    }

    private fun envelope(
        strokeCount: Int,
        inputLength: Int,
        sizeBits: Int = 2.5f.toRawBits(),
        epsilonBits: Int = 0f.toRawBits(),
    ): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use {
            it.writeInt(0x4E50494B); it.writeInt(1); it.writeInt(strokeCount)
            if (strokeCount > 0) {
                it.writeInt(0); it.writeInt(0xFF000000.toInt()); it.writeInt(sizeBits); it.writeInt(epsilonBits)
                it.writeInt(inputLength)
            }
        }
        return out.toByteArray()
    }
}
