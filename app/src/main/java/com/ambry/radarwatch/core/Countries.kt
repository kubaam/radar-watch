package com.ambry.radarwatch.core

/** Finds the country from the position, because a dash phone often has no SIM card. Made by tools/make_countries.py. */
class Countries(lines: Sequence<String>) {
    private class Ring(val lon: IntArray, val lat: IntArray) {
        private val west = lon.min()
        private val east = lon.max()
        private val south = lat.min()
        private val north = lat.max()

        /** Counts the borders to the east of the point; an odd number means inside. */
        fun crossedBy(x: Double, y: Double): Boolean {
            if (x < west || x > east || y < south || y > north) return false
            var inside = false
            var before = lon.lastIndex
            for (i in lon.indices) {
                if ((lat[i] > y) != (lat[before] > y) &&
                    x < (lon[before] - lon[i]).toDouble() * (y - lat[i]) / (lat[before] - lat[i]) + lon[i]
                ) inside = !inside
                before = i
            }
            return inside
        }
    }

    private val shapes: List<Pair<String, List<Ring>>> = lines.filter { it.isNotBlank() }.map { line ->
        line.take(2) to line.drop(3).split(';').map { ring ->
            val points = ring.split(' ').map { it.split(',') }
            Ring(IntArray(points.size) { points[it][0].toInt() }, IntArray(points.size) { points[it][1].toInt() })
        }
    }.toList()

    /** Two letters, or null at sea and in the blurred strip along the coast. */
    fun at(lat: Double, lon: Double): String? =
        shapes.find { (_, rings) -> rings.count { it.crossedBy(lon * 100, lat * 100) } % 2 == 1 }?.first

    /**
     * The borders are drawn roughly, so near them the mobile [network] decides. Elsewhere it does not: it may be the last
     * one the phone was in before it lost the signal.
     */
    fun at(lat: Double, lon: Double, network: String?): String? {
        val here = at(lat, lon)
        if (network == null || network == here) return here
        val nearNetwork = here == null || NEARBY.any { (north, east) -> at(lat + north, lon + east) == network }
        return if (nearNetwork) network else here
    }

    private companion object {
        /** About 10 km to every side. */
        val NEARBY = listOf(0.1 to 0.0, -0.1 to 0.0, 0.0 to 0.15, 0.0 to -0.15)
    }
}

/** What the driver should know about the law of the country. */
fun legalWarning(country: String): String? = when (country) {
    "DE" -> tr("V Německu řidič nesmí za jízdy používat upozornění na radary.", "In Germany drivers must not use speed camera warnings while driving.")
    "CH" -> tr("Ve Švýcarsku jsou aplikace varující před radary zakázané.", "Apps that warn about speed cameras are banned in Switzerland.")
    "FR" -> tr("Ve Francii jsou upozornění na přesnou polohu radarů zakázaná.", "In France warnings about the exact position of speed cameras are banned.")
    "BE", "CY", "KW", "LI", "MK", "TR" ->
        tr("V této zemi může být varování před radary zakázané, ověřte si místní zákon.", "Speed camera warnings may be banned in this country, check the local law.")
    else -> null
}
