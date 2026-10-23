package com.hashim.notepad.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Android PCM16 codec input is little-endian, independent of ByteBuffer's default order. */
internal fun writePcm16(buffer: ByteBuffer, pcm: ShortArray, count: Int) {
    require(count in 0..pcm.size && count * 2 <= buffer.remaining())
    buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, 0, count)
}
