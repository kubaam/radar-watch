package com.ambry.radarwatch.core

/**
 * Turns raw positions into [Fix]es. Receivers that omit speed or bearing (network fixes, test
 * providers) get them derived from the movement since an earlier position.
 */
class FixFilter {
    private var anchorLat = 0.0
    private var anchorLon = 0.0
    private var anchorTime = 0L
    private var speed = 0.0
    private var bearing: Double? = null

    fun accept(
        lat: Double,
        lon: Double,
        timeMs: Long,
        accuracyMeters: Double,
        rawSpeedMps: Double?,
        rawBearing: Double?,
    ): Fix? {
        if (accuracyMeters > MAX_ACCURACY_METERS) return null
        val elapsed = timeMs - anchorTime
        if (anchorTime != 0L && elapsed <= 0) return null

        if (anchorTime == 0L || elapsed > STALE_MS) {
            setAnchor(lat, lon, timeMs)
            speed = 0.0
            bearing = null
        } else {
            val moved = distanceMeters(anchorLat, anchorLon, lat, lon)
            if (moved >= MIN_MOVE_METERS) {
                val derived = moved / (elapsed / 1000.0)
                // A jump no car can make is a glitch: drop it, but restart from there if it persists.
                if (derived > MAX_SPEED_MPS) {
                    if (elapsed > GLITCH_MS) setAnchor(lat, lon, timeMs)
                    return null
                }
                speed = derived
                bearing = bearingDegrees(anchorLat, anchorLon, lat, lon)
                setAnchor(lat, lon, timeMs)
            } else if (elapsed > STANDSTILL_MS) {
                speed = 0.0
                setAnchor(lat, lon, timeMs)
            }
        }
        val finalSpeed = rawSpeedMps ?: speed
        val finalBearing = (rawBearing ?: bearing).takeIf { finalSpeed >= MIN_BEARING_SPEED_MPS }
        return Fix(lat, lon, finalSpeed, finalBearing, timeMs)
    }

    private fun setAnchor(lat: Double, lon: Double, timeMs: Long) {
        anchorLat = lat
        anchorLon = lon
        anchorTime = timeMs
    }

    private companion object {
        const val MAX_ACCURACY_METERS = 80.0
        const val MIN_MOVE_METERS = 8.0
        const val MAX_SPEED_MPS = 90.0
        const val STALE_MS = 30_000L
        const val STANDSTILL_MS = 5_000L
        const val GLITCH_MS = 5_000L
        const val MIN_BEARING_SPEED_MPS = 2.5
    }
}
