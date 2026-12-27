package com.ambry.radarwatch.core

/** What the driver should hear about a transmitter. */
enum class RadioNews { FOUND, CLOSE }

/**
 * Follows every transmitter by its strength. One weak sighting may be a garbled address, so it takes two, or a strong
 * one. A transmitter that goes along with the car for minutes is the driver's own or in the next car and falls silent.
 */
class RadioTracker {
    private class Track(var lastMs: Long, val firstMs: Long) {
        var sightings = 0
        var told: RadioNews? = null
    }

    private val tracks = HashMap<String, Track>()

    /** [rssi] is null when the source does not tell it. */
    fun onSighting(mac: String, rssi: Int?, nowMs: Long): RadioNews? {
        tracks.values.removeAll { nowMs - it.lastMs > FORGET_MS }
        val track = tracks.getOrPut(mac) { Track(nowMs - MIN_GAP_MS, nowMs) }
        val separate = nowMs - track.lastMs >= MIN_GAP_MS
        if (separate) {
            track.sightings++
            track.lastMs = nowMs
        }
        if (nowMs - track.firstMs > COMPANION_MS) return null
        val news = when {
            rssi != null && rssi >= CLOSE_DBM -> RadioNews.CLOSE
            track.sightings >= 2 -> RadioNews.FOUND
            else -> return null
        }
        val told = track.told
        if (told != null && told >= news) return null
        track.told = news
        return news
    }

    private companion object {
        /** About 30 m in the open. */
        const val CLOSE_DBM = -65
        const val MIN_GAP_MS = 1_000L
        const val COMPANION_MS = 3 * 60_000L
        const val FORGET_MS = 10 * 60_000L
    }
}
