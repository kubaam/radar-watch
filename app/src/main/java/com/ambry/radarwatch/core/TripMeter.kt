package com.ambry.radarwatch.core

import java.util.Locale
import kotlin.math.roundToInt

data class TripSummary(val meters: Double, val durationMs: Long, val cameras: Int) {
    fun text(): String {
        val average = (meters / durationMs * 3_600).roundToInt()
        return buildString {
            append(tr("Jízda ${"%.1f".format(Locale.ROOT, meters / 1_000).replace('.', ',')} km za ${duration(durationMs / 60_000)}", "Ride ${"%.1f".format(Locale.ROOT, meters / 1_000)} km in ${duration(durationMs / 60_000)}"))
            append(tr(", průměr $average km/h", ", average $average km/h"))
            if (cameras > 0) append(tr(", radarů $cameras", ", cameras: $cameras"))
        }
    }

    private fun duration(minutes: Long): String = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

/** Sums one ride up without anything that would tell where or how fast the car went at any moment. */
class TripMeter {
    private var last: Fix? = null
    private var startMs = 0L
    private var endMs = 0L
    private var meters = 0.0
    private val cameras = mutableListOf<SpeedCamera>()

    fun onFix(fix: Fix) {
        val previous = last
        if (previous == null && fix.speedMps < MOVING_MPS) return
        last = fix
        if (previous == null) startMs = fix.timeMs
        if (fix.speedMps >= MOVING_MPS) endMs = fix.timeMs
        if (previous == null) return
        val elapsed = fix.timeMs - previous.timeMs
        if (elapsed > GAP_MS) {
            val jump = distanceMeters(previous.lat, previous.lon, fix.lat, fix.lon)
            if (jump / elapsed * 1_000 < MAX_MPS) meters += jump
            return
        }
        // Speed is measured by itself, so standing still does not add up the wandering of the position.
        if (fix.speedMps >= MOVING_MPS) meters += (previous.speedMps + fix.speedMps) / 2 * elapsed / 1_000
    }

    fun onWarning(camera: SpeedCamera) {
        if (cameras.none { distanceMeters(it.lat, it.lon, camera.lat, camera.lon) < SAME_PLACE_METERS }) cameras += camera
    }

    /** Ends the trip and starts a new one. Null for moving the car around a parking lot. */
    fun finish(): TripSummary? {
        val summary = TripSummary(meters, endMs - startMs, cameras.size)
        last = null
        meters = 0.0
        cameras.clear()
        return summary.takeIf { it.meters >= MIN_METERS && it.durationMs > 0 }
    }

    private companion object {
        const val MOVING_MPS = 1.0
        const val GAP_MS = 10_000L
        const val MAX_MPS = 70.0
        const val MIN_METERS = 500.0
        const val SAME_PLACE_METERS = 120.0
    }
}
