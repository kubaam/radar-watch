package com.ambry.radarwatch.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class CameraKind {
    SPOT,
    SIGNAL,

    /** Start of an average-speed section. */
    SECTION,
    VARIABLE,

    /** Start of a stretch designated for measuring with mobile radars. */
    ZONE,
    REPORTED,

    /** Police seen by another driver just now; never stored. */
    PATROL,

    /** What other drivers have just met on the road; never stored either. */
    ACCIDENT, HAZARD, JAM, WORKS, CLOSED;

    val isTraffic: Boolean get() = this in TRAFFIC

    companion object {
        val TRAFFIC = listOf(ACCIDENT, HAZARD, JAM, WORKS, CLOSED)
    }
}

data class GeoPoint(val lat: Double, val lon: Double)

data class SpeedCamera(
    val source: String,
    val ref: String,
    val kind: CameraKind,
    val lat: Double,
    val lon: Double,
    val limitKph: Int? = null,
    /** Direction of travel of the vehicles this camera measures; null when unknown. */
    val travelDeg: Int? = null,
    /** True when [travelDeg] only tells the axis of the road, so either direction may be measured. */
    val eitherWay: Boolean = false,
    /** Where an average-speed section ends, when the source says so. */
    val end: GeoPoint? = null,
) {
    val id: String get() = "$source:$ref"

    /** [tolerance] should tell apart the opposite direction and still allow for a bend in the road. */
    fun measures(heading: Double, tolerance: Double = 80.0): Boolean {
        val off = angleBetween(heading, (travelDeg ?: return true).toDouble())
        return off <= tolerance || (eitherWay && off >= 180 - tolerance)
    }
}

/** One position sample. [bearing] is null while standing still or when the direction is not known yet. */
data class Fix(
    val lat: Double,
    val lon: Double,
    val speedMps: Double,
    val bearing: Double?,
    val timeMs: Long,
    /** True for a position made up by [continuedTo], which misses any bend since the last real one. */
    val estimated: Boolean = false,
) {
    val speedKph: Double get() = speedMps * 3.6

    /** Where the car is by now if it kept going straight; bridges GPS outages and short tunnels. */
    fun continuedTo(nowMs: Long): Fix? {
        val heading = (bearing ?: return null) * PI / 180
        val elapsed = nowMs - timeMs
        if (elapsed !in 1..MAX_OUTAGE_MS) return null
        val meters = speedMps * elapsed / 1000
        return copy(
            lat = lat + meters * cos(heading) / METERS_PER_DEGREE,
            lon = lon + meters * sin(heading) / METERS_PER_DEGREE / cos(lat * PI / 180),
            timeMs = nowMs,
            estimated = true,
        )
    }

    private companion object {
        const val MAX_OUTAGE_MS = 30_000L
    }
}
