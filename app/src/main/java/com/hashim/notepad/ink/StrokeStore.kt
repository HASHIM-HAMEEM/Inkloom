package com.hashim.notepad.ink

import androidx.ink.brush.Brush
import androidx.ink.brush.ExperimentalInkCustomBrushApi
import androidx.ink.brush.StockBrushes
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Stroke batch format v1: magic, version, count, then per stroke
 * [familyTag, colorArgb, size, epsilon, inputBytesLength, inputBytes].
 * Inputs use the Ink library's own gzip-compressed protobuf encoding; coordinates are page points.
 */
@OptIn(ExperimentalInkCustomBrushApi::class)
object StrokeStore {
    private const val MAGIC = 0x4E50494B // "NPIK"
    private const val VERSION = 1
    private const val TAG_PEN = 0
    private const val TAG_HIGHLIGHTER = 1
    private const val TAG_BALLPOINT = 2
    private const val TAG_PENCIL = 3
    private const val TAG_MARKER = 4
    private const val TAG_CALLIGRAPHY = 5
    private const val TAG_TAPE = 6

    // These are storage safety limits, not UI limits. They prevent corrupted database bytes from
    // turning an untrusted count/length into a large Kotlin or native allocation.
    const val MAX_BATCH_BYTES = 32 * 1024 * 1024
    const val MAX_STROKES = 100_000
    const val MAX_INPUT_BYTES = 8 * 1024 * 1024
    private const val BATCH_HEADER_BYTES = 12
    private const val STROKE_HEADER_BYTES = 20

    fun encode(strokes: List<Stroke>): ByteArray {
        require(strokes.size <= MAX_STROKES) { "Too many strokes" }
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { out ->
            out.writeInt(MAGIC); out.writeInt(VERSION); out.writeInt(strokes.size)
            for (s in strokes) {
                out.writeInt(familyTag(s))
                out.writeInt(s.brush.colorIntArgb); out.writeFloat(s.brush.size); out.writeFloat(s.brush.epsilon)
                val bytes = ByteArrayOutputStream().also { s.inputs.encode(it) }.toByteArray()
                require(bytes.size <= MAX_INPUT_BYTES) { "Stroke input batch is too large" }
                out.writeInt(bytes.size); out.write(bytes)
            }
        }
        return bos.toByteArray().also { require(it.size <= MAX_BATCH_BYTES) { "Stroke batch is too large" } }
    }

    /**
     * Decodes only after validating all allocation-driving fields. A failure must remain a failure:
     * callers editing a page must not substitute an empty writable page for corrupt stored ink.
     */
    fun decode(bytes: ByteArray): List<Stroke> {
        require(bytes.size in BATCH_HEADER_BYTES..MAX_BATCH_BYTES) { "Invalid stroke batch size" }
        DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
            require(inp.readInt() == MAGIC) { "Not a NotePad stroke batch" }
            require(inp.readInt() == VERSION) { "Unsupported stroke batch version" }
            val n = inp.readInt()
            require(n in 0..MAX_STROKES) { "Invalid stroke count" }
            require(n <= inp.available() / STROKE_HEADER_BYTES) { "Stroke count exceeds remaining bytes" }
            return buildList(n) {
                repeat(n) {
                    require(inp.available() >= STROKE_HEADER_BYTES) { "Truncated stroke header" }
                    val tag = inp.readInt()
                    require(tag in TAG_PEN..TAG_TAPE) { "Unknown stroke brush family" }
                    val color = inp.readInt()
                    val size = inp.readFloat()
                    val eps = inp.readFloat()
                    require(size.isFinite() && size > 0f && size <= MAX_BRUSH_SIZE) { "Invalid stroke brush size" }
                    require(eps.isFinite() && eps >= 0f && eps <= MAX_BRUSH_EPSILON) { "Invalid stroke brush epsilon" }
                    val length = inp.readInt()
                    require(length in 0..MAX_INPUT_BYTES && length <= inp.available()) { "Invalid stroke input length" }
                    val data = ByteArray(length)
                    inp.readFully(data)
                    val family = when (tag) {
                        TAG_HIGHLIGHTER -> StockBrushes.highlighter()
                        TAG_BALLPOINT, TAG_MARKER -> StockBrushes.marker()
                        TAG_PENCIL -> InkBrushFamilies.pencil
                        TAG_CALLIGRAPHY -> InkBrushFamilies.calligraphy
                        TAG_TAPE -> InkBrushFamilies.tape
                        else -> StockBrushes.pressurePen()
                    }
                    // Native Ink objects are constructed only after all envelope lengths and brush
                    // scalar values have passed the bounded validation above.
                    add(Stroke(Brush.createWithColorIntArgb(family, color, size, eps), StrokeInputBatch.decode(data.inputStream())))
                }
            }.also { require(inp.available() == 0) { "Trailing stroke batch bytes" } }
        }
    }

    private fun familyTag(stroke: Stroke): Int = when {
        stroke.brush.family == StockBrushes.highlighter() -> TAG_HIGHLIGHTER
        stroke.brush.family == InkBrushFamilies.pencil -> TAG_PENCIL
        stroke.brush.family == StockBrushes.marker() &&
            stroke.brush.colorIntArgb ushr 24 == MARKER_ALPHA -> TAG_MARKER
        stroke.brush.family == StockBrushes.marker() -> TAG_BALLPOINT
        stroke.brush.family == InkBrushFamilies.calligraphy -> TAG_CALLIGRAPHY
        stroke.brush.family == InkBrushFamilies.tape -> TAG_TAPE
        else -> TAG_PEN
    }

    private const val MAX_BRUSH_SIZE = 10_000f
    private const val MAX_BRUSH_EPSILON = 10_000f
    private const val MARKER_ALPHA = 0xE6
}
