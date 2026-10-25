package com.hashim.notepad.audio

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps AudioRecord and the AAC encoder alive while rotating only the muxer.
 * This removes the MediaRecorder stop/prepare/start gap between segments. It does not claim
 * physical gaplessness: device audio paths and scheduler timing still require measurement.
 */
internal class ContinuousAudioCapture(
    private val directory: File,
    initialSegmentIndex: Int,
    private val quality: AudioRecordingQuality,
    private val onSegmentFinished: (name: String, durationMs: Long) -> Unit,
    private val onFailure: (Throwable) -> Unit = {},
) {
    private var audioRecord: AudioRecord? = null
    private var codec: MediaCodec? = null
    private var thread: Thread? = null
    private var writer: SegmentWriter? = null
    private var segmentIndex = initialSegmentIndex
    private val running = AtomicBoolean(false)
    @Volatile private var paused = false
    private var activeFrames = 0L

    /** Returns false only when encoder/audio setup fails before capture starts. */
    fun start(): Boolean {
        if (running.get()) return true
        directory.mkdirs()
        val minBuffer = AudioRecord.getMinBufferSize(
            quality.sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return false
        val record = try {
            AudioRecord(
                android.media.MediaRecorder.AudioSource.MIC,
                quality.sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                (minBuffer * 2).coerceAtLeast(quality.sampleRate / 5 * 2),
            )
        } catch (_: SecurityException) {
            return false
        } catch (_: IllegalArgumentException) {
            return false
        } catch (_: UnsupportedOperationException) {
            return false
        }
        val encoder = runCatching {
            MediaCodec.createEncoderByType(MIME)
        }.getOrNull() ?: run {
            record.release()
            return false
        }
        return try {
            val format = MediaFormat.createAudioFormat(MIME, quality.sampleRate, quality.channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, 2)
                setInteger(MediaFormat.KEY_BIT_RATE, quality.bitRate)
                // KEY_MAX_INPUT_SIZE is a codec hint, not the capacity of every dequeued input
                // buffer. Keep it large enough for a normal read; queuePcm still honors the
                // actual buffer capacity below.
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, encoderMaxInputSize(minBuffer, quality.sampleRate))
            }
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("AudioRecord did not start")
            audioRecord = record
            codec = encoder
            running.set(true)
            thread = Thread(::captureLoop, "notepad-audio-capture").also { it.start() }
            true
        } catch (_: Throwable) {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { record.stop() }
            record.release()
            false
        }
    }

    fun pause() { paused = true }
    fun resume() { paused = false }

    fun stop() {
        running.set(false)
        runCatching { audioRecord?.stop() }
        val captureThread = thread
        if (captureThread != null && captureThread !== Thread.currentThread()) {
            // AudioRecord.stop() unblocks read(), while codec dequeue calls all use a finite
            // timeout. Join fully so the service cannot finalize while the encoder still owns
            // a file or can append a segment out of order.
            captureThread.join()
        }
        thread = null
    }

    private fun captureLoop() {
        val pcm = ShortArray((quality.sampleRate / 10).coerceAtLeast(1024))
        val info = MediaCodec.BufferInfo()
        var failure: Throwable? = null
        try {
            while (running.get()) {
                val read = audioRecord?.read(pcm, 0, pcm.size) ?: -1
                if (read < 0) {
                    if (!running.get()) break // stop() unblocks a pending microphone read.
                    throw IllegalStateException("AudioRecord read failed: $read")
                }
                if (read == 0) {
                    drain(info, endOfStream = false)
                    continue
                }
                if (!paused) {
                    queuePcm(pcm, read)
                }
                drain(info, endOfStream = false)
            }
            queueEndOfStream()
            drainToEnd(info)
        } catch (error: Throwable) {
            failure = error
        } finally {
            running.set(false)
            runCatching { audioRecord?.release() }
            audioRecord = null
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            codec = null
            try { finishWriter() } catch (error: Throwable) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        failure?.let { runCatching { onFailure(it) } }
    }

    /** Never discards or truncates a PCM read merely because codec input slots are smaller. */
    private fun queuePcm(pcm: ShortArray, sampleCount: Int) {
        val deadline = SystemClock.elapsedRealtime() + EOS_TIMEOUT_MS
        var offset = 0
        while (offset < sampleCount) {
            while (SystemClock.elapsedRealtime() < deadline) {
                val encoder = codec ?: throw IllegalStateException("AAC encoder disappeared")
                val input = encoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (input == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    drainAvailable(MediaCodec.BufferInfo())
                    continue
                }
                if (input < 0) throw IllegalStateException("AAC input buffer unavailable: $input")
                val buffer = encoder.getInputBuffer(input)
                    ?: throw IllegalStateException("AAC input buffer is null")
                buffer.clear()
                val chunk = pcm16Chunks(
                    totalSamples = sampleCount - offset,
                    inputCapacityBytes = buffer.remaining(),
                    sampleRate = quality.sampleRate,
                    startFrame = activeFrames,
                ).firstOrNull() ?: return
                val bytes = chunk.sampleCount * 2
                writePcm16Chunk(buffer, pcm, offset + chunk.offsetSamples, chunk.sampleCount)
                encoder.queueInputBuffer(input, 0, bytes, chunk.presentationTimeUs, 0)
                activeFrames += chunk.sampleCount
                offset += chunk.sampleCount
                break
            }
            if (SystemClock.elapsedRealtime() >= deadline) throw IllegalStateException("Timed out queueing PCM")
        }
    }

    private fun queueEndOfStream() {
        val encoder = codec ?: return
        val deadline = SystemClock.elapsedRealtime() + EOS_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            val input = encoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (input >= 0) {
                encoder.queueInputBuffer(
                    input,
                    0,
                    0,
                    activeFrames * 1_000_000L / quality.sampleRate,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                return
            }
            if (input != MediaCodec.INFO_TRY_AGAIN_LATER) {
                throw IllegalStateException("AAC EOS input buffer unavailable: $input")
            }
            drainAvailable(MediaCodec.BufferInfo())
        }
        throw IllegalStateException("Timed out queueing AAC EOS")
    }

    private fun drain(info: MediaCodec.BufferInfo, endOfStream: Boolean) {
        val encoder = codec ?: return
        var output = encoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
        while (output >= 0) {
            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                val data = encoder.getOutputBuffer(output)
                if (data != null) {
                    val ptsUs = info.presentationTimeUs.coerceAtLeast(0)
                    if (writer == null || AudioSegmentTiming.shouldRotate(writer!!.firstPtsUs, ptsUs)) {
                        finishWriter()
                        writer = SegmentWriter(File(directory, nextName()), encoder.outputFormat)
                    }
                    writer?.write(data, info, ptsUs)
                }
            }
            encoder.releaseOutputBuffer(output, false)
            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            output = encoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
        }
        if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && writer == null) {
            // The first real buffer creates the writer with the stable output format.
        }
        if (endOfStream) finishWriter()
    }

    private fun drainAvailable(info: MediaCodec.BufferInfo) {
        drain(info, endOfStream = false)
    }

    /** EOS output can arrive several dequeue calls after EOS is queued; do not finalize early. */
    private fun drainToEnd(info: MediaCodec.BufferInfo) {
        val encoder = codec ?: return
        val deadline = SystemClock.elapsedRealtime() + EOS_TIMEOUT_MS
        var sawEos = false
        while (!sawEos && SystemClock.elapsedRealtime() < deadline) {
            val output = encoder.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
            when {
                output >= 0 -> {
                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                        val data = encoder.getOutputBuffer(output)
                        if (data != null) {
                            val ptsUs = info.presentationTimeUs.coerceAtLeast(0)
                            if (writer == null || AudioSegmentTiming.shouldRotate(writer!!.firstPtsUs, ptsUs)) {
                                finishWriter()
                                writer = SegmentWriter(File(directory, nextName()), encoder.outputFormat)
                            }
                            writer?.write(data, info, ptsUs)
                        }
                    }
                    sawEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    encoder.releaseOutputBuffer(output, false)
                }
                output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                output == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                else -> throw IllegalStateException("AAC output dequeue failed: $output")
            }
        }
        if (!sawEos) throw IllegalStateException("Timed out draining AAC EOS")
        finishWriter()
    }

    private fun nextName(): String = String.format(Locale.ROOT, "segment-%04d.m4a.tmp", segmentIndex++)

    private fun finishWriter() {
        val current = writer ?: return
        writer = null
        current.finish()?.let { onSegmentFinished(it.first, it.second) }
    }

    private class SegmentWriter(private val temp: File, format: MediaFormat) {
        private val completed = File(temp.parentFile, temp.name.removeSuffix(".tmp"))
        private val muxer = MediaMuxer(temp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val track = muxer.addTrack(format)
        private var started = false
        var firstPtsUs: Long = -1L
            private set
        private var lastPtsUs = 0L

        init { muxer.start(); started = true }

        fun write(source: ByteBuffer, info: MediaCodec.BufferInfo, ptsUs: Long) {
            if (firstPtsUs < 0) firstPtsUs = ptsUs
            lastPtsUs = ptsUs
            val duplicate = source.duplicate()
            duplicate.position(info.offset)
            duplicate.limit(info.offset + info.size)
            val rebased = MediaCodec.BufferInfo().apply {
                set(0, info.size, AudioSegmentTiming.rebasePtsUs(ptsUs, firstPtsUs), info.flags)
            }
            // BufferInfo is rebased to offset zero; slice the payload as well so
            // codecs returning a non-zero output offset do not write wrong bytes.
            muxer.writeSampleData(track, duplicate.slice(), rebased)
        }

        fun finish(): Pair<String, Long>? {
            if (!started) return null
            val stopped = runCatching { muxer.stop() }.isSuccess
            muxer.release()
            started = false
            if (!stopped || !temp.renameTo(completed) || completed.length() == 0L) {
                temp.delete()
                completed.delete()
                return null
            }
            val duration = AudioSegmentTiming.durationMs(firstPtsUs, lastPtsUs)
            return completed.name to duration
        }
    }

    private companion object {
        const val MIME = "audio/mp4a-latm"
        const val CODEC_TIMEOUT_US = 10_000L
        const val EOS_TIMEOUT_MS = 10_000L
    }
}
