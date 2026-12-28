package com.ambry.radarwatch.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Tells the speed limit of the road under the car. */
class RoadLimits(private val roads: RoadFile) {
    private var shown = UNKNOWN
    private var next = UNKNOWN
    private var seenNext = 0

    /** The limit in km/h, or null when the map does not know it. Changes only after two fixes in a row agree. */
    fun onFix(fix: Fix): Int? {
        val heading = fix.bearing
        if (heading != null) {
            val found = find(fix, heading)
            seenNext = if (found == next) seenNext + 1 else 1
            next = found
            if (seenNext >= AGREEING_FIXES) shown = found
        }
        return shown.takeIf { it != UNKNOWN }
    }

    private fun find(fix: Fix, heading: Double): Int {
        val lat = (fix.lat * RoadFile.UNITS).roundToInt()
        val lon = (fix.lon * RoadFile.UNITS).roundToInt()
        val row = Math.floorDiv(lat - roads.south, roads.cellLat)
        val column = Math.floorDiv(lon - roads.west, roads.cellLon)
        val data = roads.data
        val east = METERS * cos(fix.lat * PI / 180)
        val y = lat - roads.south - row * roads.cellLat
        val x = lon - roads.west - column * roads.cellLon

        // The best matching road for each limit.
        val scores = HashMap<Int, Double>()
        roads.lines(row, column) { along, against, _, at, points ->
            for (i in 0 until points - 1) {
                val p = at + i * 4
                // Metres from the car.
                val ay = (data.getShort(p) - y) * METERS
                val ax = (data.getShort(p + 2) - x) * east
                val dy = (data.getShort(p + 4) - y) * METERS - ay
                val dx = (data.getShort(p + 6) - x) * east - ax
                val length = dx * dx + dy * dy
                if (length == 0.0) continue
                val part = (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
                val distance = hypot(ax + part * dx, ay + part * dy)
                if (distance > ROAD_METERS) continue
                val off = angleBetween(heading, Math.toDegrees(Math.atan2(dx, dy)))
                val limit = if (off <= 90) along else against
                val turn = minOf(off, 180 - off)
                if (limit == FORBIDDEN || turn > ROAD_DEGREES) continue
                val score = distance + turn * METERS_PER_TURNED_DEGREE
                if (score < (scores[limit] ?: Double.MAX_VALUE)) scores[limit] = score
            }
        }
        val best = scores.minByOrNull { it.value } ?: return UNKNOWN
        val rivals = scores.filterValues { it - best.value < RIVAL_METERS }.keys
        return when {
            rivals.size == 1 -> best.key
            // Two roads fit equally well, typically where the limit changes or roads run side by side.
            shown in rivals -> shown
            else -> UNKNOWN
        }
    }

    private companion object {
        const val UNKNOWN = 0
        const val FORBIDDEN = 255
        const val METERS = RoadFile.METERS
        const val AGREEING_FIXES = 2
        const val ROAD_METERS = 25.0
        const val ROAD_DEGREES = 35.0
        const val METERS_PER_TURNED_DEGREE = 0.3
        const val RIVAL_METERS = 5.0
    }
}

/** Decides when to tell the driver to slow down. */
class SpeedingAlarm {
    private var limit: Int? = null
    private var overSinceMs: Long? = null
    private var said = false
    private var knownAtMs = 0L

    /** True once per limit after [SUSTAINED_MS] of going more than [margin] km/h over it; 0 turns it off. */
    fun onFix(fix: Fix, limitKph: Int?, margin: Int): Boolean {
        val last = limit
        // The map often loses the limit for a moment at a junction, and it is still the same one behind it.
        if (limitKph == null && margin != 0 && last != null && fix.timeMs - knownAtMs < UNKNOWN_MS) {
            overSinceMs = null
            if (fix.speedKph <= last) said = false
            return false
        }
        if (limitKph != null) knownAtMs = fix.timeMs
        if (limitKph != limit || limitKph == null || margin == 0 || fix.speedKph <= limitKph) {
            limit = limitKph
            overSinceMs = null
            said = false
        }
        if (limitKph == null || margin == 0) return false
        if (fix.speedKph <= limitKph + margin) {
            overSinceMs = null
            return false
        }
        val since = overSinceMs ?: fix.timeMs.also { overSinceMs = it }
        if (said || fix.timeMs - since < SUSTAINED_MS) return false
        said = true
        return true
    }

    companion object {
        /** Offered margins in km/h; 0 means never. */
        val MARGINS = listOf(0, 5, 10, 20)

        /** Time to brake after passing a sign, and to finish overtaking. */
        private const val SUSTAINED_MS = 5_000L
        private const val UNKNOWN_MS = 10_000L
    }
}
