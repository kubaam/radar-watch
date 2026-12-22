package com.ambry.radarwatch.core

enum class CameraKind {
    SPOT,
    SIGNAL,

    /** Start of an average-speed section. */
    SECTION,
    VARIABLE,

    /** Start of a stretch designated for measuring with mobile radars. */
    ZONE,
    REPORTED,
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

    fun measures(heading: Double): Boolean {
        val off = angleBetween(heading, (travelDeg ?: return true).toDouble())
        return off <= DIRECTION_TOLERANCE || (eitherWay && off >= 180 - DIRECTION_TOLERANCE)
    }

    private companion object {
        /** Generous, because the stored direction may span a bend in the road. */
        const val DIRECTION_TOLERANCE = 60.0
    }
}

/** One position sample. [bearing] is null while standing still or when the direction is not known yet. */
data class Fix(
    val lat: Double,
    val lon: Double,
    val speedMps: Double,
    val bearing: Double?,
    val timeMs: Long,
) {
    val speedKph: Double get() = speedMps * 3.6
}
