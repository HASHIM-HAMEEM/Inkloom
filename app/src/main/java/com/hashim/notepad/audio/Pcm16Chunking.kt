package com.hashim.notepad.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A lossless slice of a PCM16 read, with a timestamp from the sample clock. */
internal data class Pcm16Chunk(
    val offsetSamples: Int,
    val sampleCount: Int,
    val presentationTimeUs: Long,
)

/**
 * Splits a PCM16 read to the capacity of the actual codec input buffer. Every slice contains a
 * whole number of samples, so no bytes are dropped or split between codec input buffers.
 */
internal fun pcm16Chunks(
    totalSamples: Int,
    inputCapacityBytes: Int,
    sampleRate: Int,
    startFrame: Long = 0L,
): List<Pcm16Chunk> {
    require(totalSamples >= 0) { "totalSamples must not be negative" }
    require(inputCapacityBytes >= 2) { "PCM16 input capacity must hold at least one sample" }
    require(sampleRate > 0) { "sampleRate must be positive" }
    require(startFrame >= 0) { "startFrame must not be negative" }
    val maxSamples = inputCapacityBytes / 2
    require(maxSamples > 0) { "PCM16 input capacity must be even and non-zero" }
    return buildList {
        var offset = 0
        while (offset < totalSamples) {
            val count = minOf(maxSamples, totalSamples - offset)
            add(
                Pcm16Chunk(
                    offsetSamples = offset,
                    sampleCount = count,
                    presentationTimeUs = (startFrame + offset) * 1_000_000L / sampleRate,
                ),
            )
            offset += count
        }
    }
}

/** Writes a slice without relying on the platform/default ByteBuffer byte order. */
internal fun writePcm16Chunk(
    buffer: ByteBuffer,
    pcm: ShortArray,
    offsetSamples: Int,
    sampleCount: Int,
) {
    require(offsetSamples >= 0 && sampleCount >= 0 && offsetSamples + sampleCount <= pcm.size)
    require(sampleCount * 2 <= buffer.remaining())
    val bytes = sampleCount * 2
    buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, offsetSamples, sampleCount)
    buffer.position(buffer.position() + bytes)
}

/** KEY_MAX_INPUT_SIZE is a byte count; keep it comfortably above normal short reads. */
internal fun encoderMaxInputSize(minBufferBytes: Int, sampleRate: Int): Int =
    maxOf(minBufferBytes * 2, sampleRate / 5 * 2, 4_096)
