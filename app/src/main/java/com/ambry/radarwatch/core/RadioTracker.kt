package com.ambry.radarwatch.core

/** What the driver should hear about a transmitter. */
enum class RadioNews { FOUND, CLOSE }

/**
 * Follows every transmitter by its strength. A captured frame may carry a garbled address, so a weak one has
 * to come twice. A transmitter that goes along with the car for minutes is the driver's own or in the next car and falls silent.
 */
class RadioTracker {
    private class Track(var lastMs: Long, var firstMs: Long) {
        var sightings = 0
        var told: RadioNews? = null
    }

    private val tracks = HashMap<String, Track>()
    private val lastNews = HashMap<String, Pair<RadioNews, Long>>()

    /** [rssi] is null when the source does not tell it. [checked] sightings come from the radio free of errors. */
    fun onSighting(mac: String, rssi: Int?, nowMs: Long, checked: Boolean = false, maker: String = mac): RadioNews? {
        tracks.values.removeAll { nowMs - it.lastMs > FORGET_MS }
        val track = tracks.getOrPut(mac) { Track(nowMs - MIN_GAP_MS, nowMs) }
        // Met again, for example at the next crossroads: that is no companion.
        if (nowMs - track.lastMs > COMPANION_GAP_MS) track.firstMs = nowMs
        val separate = nowMs - track.lastMs >= MIN_GAP_MS
        if (separate) {
            track.sightings++
            track.lastMs = nowMs
        }
        // Even what was heard from afar for minutes is news once it comes close.
        if (nowMs - track.firstMs > COMPANION_MS && (rssi == null || rssi < CLOSE_DBM)) return null
        val news = when {
            rssi != null && rssi >= CLOSE_DBM -> RadioNews.CLOSE
            checked || track.sightings >= 2 -> RadioNews.FOUND
            else -> return null
        }
        val told = track.told
        if (told != null && told >= news) return null
        // Many addresses at once are one place, or somebody playing with a transmitter.
        val source = maker.lowercase().filter { it.isLetter() }.ifEmpty { maker } // "RAMER 10" and "ramer7" are one maker.
        val recent = lastNews[source]
        if (recent != null && nowMs - recent.second < MAKER_QUIET_MS && recent.first >= news) return null
        lastNews[source] = news to nowMs
        track.told = news
        return news
    }

    private companion object {
        /** About 30 m in the open. */
        const val CLOSE_DBM = -65
        /** Short, because a radio in a shop must not hide the police car behind it. */
        const val MAKER_QUIET_MS = 15_000L
        const val COMPANION_GAP_MS = 60_000L
        const val MIN_GAP_MS = 1_000L
        const val COMPANION_MS = 3 * 60_000L
        /** A companion is heard far more often, and equipment passed again on the way back must be told again. */
        const val FORGET_MS = 3 * 60_000L
    }
}
