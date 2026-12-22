package com.ambry.radarwatch.core

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Tells the speed limit of the road under the car from the file packed by tools/make_limits.py. */
class RoadLimits(file: ByteBuffer) {
    private val data = file.asReadOnlyBuffer()
    private val rows = data.getInt(4)
    private val columns = data.getInt(8)
    private val south = data.getInt(12)
    private val west = data.getInt(16)
    private val cellLat = data.getInt(20)
    private val cellLon = data.getInt(24)

    private var shown = UNKNOWN
    private var next = UNKNOWN
    private var seenNext = 0

    init {
        require(data.getInt(0) == MAGIC) { "Not a file with speed limits" }
    }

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
        val lat = (fix.lat * UNITS).roundToInt()
        val lon = (fix.lon * UNITS).roundToInt()
        val row = Math.floorDiv(lat - south, cellLat)
        val column = Math.floorDiv(lon - west, cellLon)
        if (row !in 0 until rows || column !in 0 until columns) return UNKNOWN
        val east = METERS * cos(fix.lat * PI / 180)
        val y = lat - south - row * cellLat
        val x = lon - west - column * cellLon

        // The best matching road for each limit.
        val scores = HashMap<Int, Double>()
        val index = HEADER_BYTES + (row * columns + column) * 4
        var at = data.getInt(index)
        val end = data.getInt(index + 4)
        while (at < end) {
            val along = data.get(at).toInt() and 0xFF
            val against = data.get(at + 1).toInt() and 0xFF
            val points = data.get(at + 2).toInt() and 0xFF
            at += 3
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
            at += points * 4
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
        const val MAGIC = 0x52574C31
        const val HEADER_BYTES = 28
        const val UNKNOWN = 0
        const val FORBIDDEN = 255
        const val UNITS = 1e5
        const val METERS = METERS_PER_DEGREE / UNITS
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

    /** True once per limit after [SUSTAINED_MS] of going more than [margin] km/h over it; 0 turns it off. */
    fun onFix(fix: Fix, limitKph: Int?, margin: Int): Boolean {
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
    }
}
