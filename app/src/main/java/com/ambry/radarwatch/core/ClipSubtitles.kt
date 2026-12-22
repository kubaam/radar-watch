package com.ambry.radarwatch.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class TrackPoint(val timeMs: Long, val lat: Double, val lon: Double, val speedKph: Int)

/** Where one segment ended up in the saved clip. */
data class ClipSpan(val startMs: Long, val durationMs: Long, val offsetMs: Long)

/** SRT subtitles with the time, speed and position for every second of a saved clip. */
fun clipSubtitles(spans: List<ClipSpan>, track: List<TrackPoint>, zone: ZoneId = ZoneId.systemDefault()): String {
    val clock = DateTimeFormatter.ofPattern("d. M. yyyy HH:mm:ss", Locale.ROOT).withZone(zone)
    val cues = track.mapNotNull { point ->
        val span = spans.find { point.timeMs - it.startMs in 0 until it.durationMs } ?: return@mapNotNull null
        span.offsetMs + point.timeMs - span.startMs to point
    }
    return cues.mapIndexed { index, (from, point) ->
        val to = minOf(from + 1_000, cues.getOrNull(index + 1)?.first ?: Long.MAX_VALUE)
        "%d\n%s --> %s\n%s  %d km/h\n%.5f, %.5f\n".format(
            Locale.ROOT, index + 1, srtTime(from), srtTime(to),
            clock.format(Instant.ofEpochMilli(point.timeMs)), point.speedKph, point.lat, point.lon,
        )
    }.joinToString("\n")
}

private fun srtTime(ms: Long): String =
    "%02d:%02d:%02d,%03d".format(Locale.ROOT, ms / 3_600_000, ms / 60_000 % 60, ms / 1_000 % 60, ms % 1_000)
