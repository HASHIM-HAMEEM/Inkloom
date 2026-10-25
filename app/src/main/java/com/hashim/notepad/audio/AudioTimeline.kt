package com.hashim.notepad.audio

import com.hashim.notepad.data.AudioMarker
import com.hashim.notepad.data.InkTimestamp
import kotlin.jvm.JvmName

data class AudioSegmentPosition(val segmentIndex: Int, val offsetMs: Long)

data class AudioPause(val startedAtMs: Long, val endedAtMs: Long? = null)

data class AudioPlaybackSegment(
    val name: String,
    val durationMs: Long,
    val available: Boolean,
)

object AudioTimeline {
    fun pausesFromMarkers(markers: List<AudioMarker>): List<AudioPause> {
        val open = ArrayDeque<Long>()
        return buildList {
            markers.asSequence()
                .filter { it.kind == "pause-start" || it.kind == "pause-end" }
                .sortedBy(AudioMarker::timeMs)
                .forEach { marker ->
                    if (marker.kind == "pause-start") open.addLast(marker.timeMs)
                    else if (open.isNotEmpty()) add(AudioPause(open.removeLast(), marker.timeMs))
                }
            open.forEach { add(AudioPause(it)) }
        }
    }

    /** Maps recording-clock time (including pauses) to playable audio time. */
    fun audioPositionAt(recordingElapsedMs: Long, pauses: List<AudioPause>): Long {
        val elapsed = recordingElapsedMs.coerceAtLeast(0)
        val pausedMs = pauses.sumOf { pause ->
            val start = pause.startedAtMs.coerceAtLeast(0)
            if (start >= elapsed) 0L else {
                val end = (pause.endedAtMs ?: elapsed).coerceIn(start, elapsed)
                (end - start).coerceAtLeast(0)
            }
        }
        return (elapsed - pausedMs).coerceAtLeast(0)
    }

    @JvmName("audioPositionAtMarkers")
    fun audioPositionAt(recordingElapsedMs: Long, markers: List<AudioMarker>): Long =
        audioPositionAt(recordingElapsedMs, pausesFromMarkers(markers))

    /**
     * Retains a slot for every persisted segment. Missing/corrupt files are not removed from the
     * timeline, so later links keep their recorded positions and the UI can report the gap.
     */
    fun playbackPlan(
        names: List<String>,
        knownDurationsMs: List<Long?>,
        totalDurationMs: Long,
    ): List<AudioPlaybackSegment> {
        require(names.size == knownDurationsMs.size)
        val knownTotal = knownDurationsMs.sumOf { it?.coerceAtLeast(0L) ?: 0L }
        val missingCount = knownDurationsMs.count { it == null }
        val remaining = (totalDurationMs.coerceAtLeast(0L) - knownTotal).coerceAtLeast(0L)
        val fallback = if (missingCount == 0) 0L else remaining / missingCount
        var remainder = if (missingCount == 0) 0L else remaining % missingCount
        return names.mapIndexed { index, name ->
            val known = knownDurationsMs[index]
            val duration = known?.coerceAtLeast(0L) ?: (fallback + if (remainder-- > 0) 1L else 0L)
            AudioPlaybackSegment(name, duration, known != null && duration > 0L)
        }
    }

    fun segmentAt(durationsMs: List<Long>, positionMs: Long): AudioSegmentPosition? {
        if (durationsMs.isEmpty()) return null
        var remaining = positionMs.coerceAtLeast(0)
        durationsMs.forEachIndexed { index, duration ->
            val length = duration.coerceAtLeast(0)
            if (remaining < length || index == durationsMs.lastIndex) {
                return AudioSegmentPosition(index, remaining.coerceAtMost(length))
            }
            remaining -= length
        }
        return null
    }

    fun isDimmed(itemTimeMs: Long, playheadMs: Long): Boolean = itemTimeMs > playheadMs

    fun latestVisible(items: List<InkTimestamp>, pageId: String, playheadMs: Long): InkTimestamp? =
        items.asSequence()
            .filter { it.pageId == pageId && it.timeMs <= playheadMs }
            .maxByOrNull(InkTimestamp::timeMs)

    fun pageMarkers(items: List<InkTimestamp>, pageId: String): List<Long> =
        items.asSequence().filter { it.pageId == pageId }.map(InkTimestamp::timeMs).distinct().sorted().toList()
}
