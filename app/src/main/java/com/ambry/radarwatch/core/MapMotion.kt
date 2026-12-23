package com.ambry.radarwatch.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

data class MapPose(val lat: Double, val lon: Double, val heading: Double)

/**
 * Moves the map smoothly between positions that come once a second. It keeps going in the last direction, so the
 * picture is not late, and lets the difference from every new position fade away instead of jumping.
 */
class MapMotion {
    private var fix: Fix? = null
    private var heading = 0.0
    private var fixedAt = 0L
    private var errorNorth = 0.0
    private var errorEast = 0.0
    private var errorHeading = 0.0

    fun onFix(next: Fix, nowMs: Long) {
        val shown = at(nowMs)
        // The direction is unknown while standing, so keep the last one instead of turning the map north.
        val turned = next.bearing ?: heading
        errorNorth = 0.0
        errorEast = 0.0
        errorHeading = 0.0
        if (shown != null) {
            val north = (shown.lat - next.lat) * METERS_PER_DEGREE
            val east = (shown.lon - next.lon) * METERS_PER_DEGREE * cos(next.lat * PI / 180)
            if (hypot(north, east) < JUMP_METERS) {
                errorNorth = north
                errorEast = east
                errorHeading = ((shown.heading - turned) % 360 + 540) % 360 - 180
            }
        }
        fix = next
        heading = turned
        fixedAt = nowMs
    }

    /** Null before the first position. */
    fun at(nowMs: Long): MapPose? {
        val fix = fix ?: return null
        val age = (nowMs - fixedAt).coerceAtLeast(0)
        val meters = if (fix.bearing == null) 0.0 else fix.speedMps * age.coerceAtMost(PREDICT_MS) / 1000
        val rest = exp(-age / FADE_MS)
        val north = meters * cos(heading * PI / 180) + errorNorth * rest
        val east = meters * sin(heading * PI / 180) + errorEast * rest
        return MapPose(
            fix.lat + north / METERS_PER_DEGREE,
            fix.lon + east / METERS_PER_DEGREE / cos(fix.lat * PI / 180),
            (heading + errorHeading * rest + 360) % 360,
        )
    }

    /** False when the next frame would look the same. */
    fun moving(nowMs: Long): Boolean = fix != null && nowMs - fixedAt < SETTLED_MS

    private companion object {
        const val PREDICT_MS = 2_000L
        const val FADE_MS = 500.0
        const val SETTLED_MS = 3_000L

        /** A new ride or the end of a tunnel, not an error of GPS. */
        const val JUMP_METERS = 200.0
    }
}

/** How much road ahead to show at this speed: a kilometre in town, three on a motorway. */
fun metersAheadAt(speedKph: Double): Double = 1_000 + ((speedKph - 50) / 80).coerceIn(0.0, 1.0) * 2_000
