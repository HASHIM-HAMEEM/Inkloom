package com.hashim.notepad.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class Pcm16ChunkingTest {
    @Test
    fun chunksEverySampleExactlyOnceAndTimestampsFollowSampleClock() {
        val chunks = pcm16Chunks(totalSamples = 10, inputCapacityBytes = 8, sampleRate = 1_000)

        assertEquals(listOf(0, 4, 8), chunks.map { it.offsetSamples })
        assertEquals(listOf(4, 4, 2), chunks.map { it.sampleCount })
        assertEquals(listOf(0L, 4_000L, 8_000L), chunks.map { it.presentationTimeUs })
        assertEquals(10, chunks.sumOf { it.sampleCount })
    }

    @Test
    fun chunkingPreservesSamplesAndWritesLittleEndian() {
        val samples = shortArrayOf(0x1234, -1, Short.MIN_VALUE, 0x0102, -2)
        val chunks = pcm16Chunks(samples.size, inputCapacityBytes = 6, sampleRate = 48_000)
        val output = ByteBuffer.allocate(samples.size * 2)

        chunks.forEach { chunk ->
            writePcm16Chunk(output, samples, chunk.offsetSamples, chunk.sampleCount)
        }

        assertArrayEquals(byteArrayOf(0x34, 0x12, -1, -1, 0, -128, 0x02, 0x01, -2, -1), output.array())
    }

    @Test
    fun maxInputSizeCoversAtLeastOneNormalReadAndKeepsEvenByteCount() {
        val size = encoderMaxInputSize(minBufferBytes = 960, sampleRate = 48_000)
        assertEquals(19_200, size)
        assertEquals(0, size % 2)
    }
}
