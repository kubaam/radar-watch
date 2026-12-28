package com.ambry.radarwatch.core

/** One finished MP4 file of the rolling buffer. [basePtsUs] is the camera time of its first sample. */
data class SegmentInfo(
    val startMs: Long,
    val basePtsUs: Long,
    val durationMs: Long,
    val sizeBytes: Long = 0,
) {
    val fileName get() = "seg_${startMs}_${basePtsUs}_$durationMs.mp4"

    companion object {
        private val NAME = Regex("""seg_(\d{1,18})_(\d{1,18})_(\d{1,18})\.mp4""")

        fun parse(name: String, sizeBytes: Long): SegmentInfo? {
            val (start, pts, duration) = NAME.matchEntire(name)?.destructured ?: return null
            return SegmentInfo(start.toLong(), pts.toLong(), duration.toLong(), sizeBytes)
        }
    }
}

/** Which segments of the rolling buffer to delete and which to save. */
object DashcamBufferPolicy {
    const val SEGMENT_SECONDS = 10
    const val DEFAULT_BUFFER_MINUTES = 3
    const val MAX_BUFFER_BYTES = 768L * 1024L * 1024L
    val ALLOWED_BUFFER_MINUTES = listOf(1, 3, 5)

    /** A longer pause means another ride. */
    private const val MAX_PAUSE_MS = 60_000L

    fun sanitizeBufferMinutes(minutes: Int): Int =
        if (minutes in ALLOWED_BUFFER_MINUTES) minutes else DEFAULT_BUFFER_MINUTES

    /**
     * Start time for the next segment. A phone that ran flat may wake up with its clock in the past, and a segment older
     * than the last ride would be deleted at once, so time then goes on from the newest one in [stored].
     */
    // shortcut: until the clock is right, clips carry a wrong date, have no subtitles and may begin with the end of the last ride
    fun nextStartMs(stored: List<SegmentInfo>, nowMs: Long): Long {
        val newest = stored.maxByOrNull { it.startMs } ?: return nowMs
        return if (nowMs > newest.startMs) nowMs else newest.startMs + newest.durationMs
    }

    /** The oldest segments that the newer ones make redundant. The newest one always stays. */
    fun segmentsToPrune(
        segments: List<SegmentInfo>,
        maxBufferMs: Long,
        maxBufferBytes: Long = MAX_BUFFER_BYTES,
    ): List<SegmentInfo> {
        var newerMs = 0L
        var bytes = 0L
        return segments.sortedByDescending { it.startMs }.filterIndexed { index, segment ->
            bytes += segment.sizeBytes
            val redundant = index > 0 && (newerMs >= maxBufferMs || bytes > maxBufferBytes)
            newerMs += segment.durationMs
            redundant
        }
    }

    /** Rotation for the whole clip out of (rotation, duration) pairs: the one that lasted longest, not that of a fallen phone. */
    fun clipRotation(segments: List<Pair<Int, Long>>): Int =
        segments.groupBy({ it.first }, { it.second }).maxByOrNull { (_, durations) -> durations.sum() }?.key ?: 0

    /** The newest segments of the last ride that cover at least [targetMs], oldest first. */
    fun selectClipSegments(segments: List<SegmentInfo>, targetMs: Long): List<SegmentInfo> {
        val picked = ArrayDeque<SegmentInfo>()
        var coveredMs = 0L
        for (segment in segments.sortedByDescending { it.startMs }) {
            val newer = picked.firstOrNull()
            if (coveredMs >= targetMs) break
            if (newer != null && newer.startMs - (segment.startMs + segment.durationMs) > MAX_PAUSE_MS) break
            picked.addFirst(segment)
            coveredMs += segment.durationMs
        }
        return picked
    }
}
