package com.ambry.radarwatch.data

import android.content.Context
import com.ambry.radarwatch.core.GeoBox
import com.ambry.radarwatch.core.Parsers
import com.ambry.radarwatch.core.SpeedCamera
import com.ambry.radarwatch.core.tilesAround
import com.ambry.radarwatch.core.tr
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** Downloads camera databases into [CameraDb]. All calls block; run them off the main thread. */
class CameraUpdater(context: Context) {
    private val assets = context.applicationContext.assets
    private val db = CameraDb.get(context)
    private val retryAt = ConcurrentHashMap<String, Long>()
    private val failures = ConcurrentHashMap<String, Int>()

    /** Loads the bundled snapshot so the very first drive works offline. */
    fun seedIfEmpty() {
        val known = db.regionUpdates()
        if ("$MAPATLAS_REGION$HOME_COUNTRY" !in known) {
            db.replaceRegion("$MAPATLAS_REGION$HOME_COUNTRY", Parsers.mapAtlas(asset("mapatlas_cz.geojson")), 0)
        }
        if (MOST_REGION !in known) db.replaceRegion(MOST_REGION, Parsers.most(asset("most.geojson")), 0)
        if (OSM_REGION !in known) {
            db.replaceRegion(OSM_REGION, Parsers.overpass(asset("osm_cz.json")), 0)
        }
    }

    /**
     * Refreshes whatever is older than a week. Returns messages about what happened, empty when
     * everything was fresh or is waiting for its retry time.
     */
    fun refresh(country: String, position: Pair<Double, Double>?, force: Boolean = false): List<String> {
        val now = System.currentTimeMillis()
        val updates = db.regionUpdates()
        val messages = mutableListOf<String>()

        fun update(region: String, label: String, box: GeoBox? = null, load: () -> List<SpeedCamera>) {
            val due = now - (updates[region] ?: 0) > MAX_AGE_MS
            if (!force && (!due || now < (retryAt[region] ?: 0))) return
            messages += try {
                val cameras = load()
                // An empty answer for a region that had data means a broken source, not a camera-free country.
                if (cameras.isEmpty() && box == null) throw IOException(tr("prázdná odpověď", "empty answer"))
                db.replaceRegion(region, cameras, now, Parsers.SOURCE_OSM.takeIf { box != null }, box)
                failures.remove(region)
                tr("$label: ${cameras.size} radarů", "$label: ${cameras.size} cameras")
            } catch (e: IOException) {
                postpone(region, now)
                "$label: ${e.message ?: e.javaClass.simpleName}"
            } catch (e: org.json.JSONException) {
                postpone(region, now)
                tr("$label: neplatná data", "$label: invalid data")
            } catch (e: IllegalStateException) {
                postpone(region, now)
                "$label: ${e.message}"
            }
        }

        update("$MAPATLAS_REGION$country", "MapAtlas $country") {
            Parsers.mapAtlas(request("https://mapatlas.eu/data/camera-index/$country.geojson"))
        }
        if (country == HOME_COUNTRY) update(MOST_REGION, tr("Město Most", "City of Most")) { Parsers.most(request(MOST_DATA)) }
        for (tile in position?.let { (lat, lon) -> tilesAround(lat, lon) }.orEmpty()) {
            update("osm:tile:${tile.name}", "OpenStreetMap ${tile.name}", tile.box) { Parsers.overpass(request("$WORLD_TILES/${tile.name}.json")) }
        }
        return messages
    }

    private fun postpone(region: String, now: Long) {
        val count = failures.merge(region, 1, Int::plus) ?: 1
        val delay = (BASE_RETRY_MS shl (count - 1).coerceAtMost(5)) + Random.nextLong(BASE_RETRY_MS)
        retryAt[region] = now + delay
    }

    private fun request(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 90_000
            connection.setRequestProperty("User-Agent", "RadarWatch/1.0 (Android)")
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun asset(name: String): String = assets.open(name).bufferedReader().use { it.readText() }

    companion object {
        const val HOME_COUNTRY = "CZ"
        private const val MAPATLAS_REGION = "mapatlas:"
        private const val MOST_REGION = "most"
        private const val MOST_DATA =
            "https://opendata.mesto-most.cz/api/download/v1/items/05e82cc6b3c8497b8a8abc5101ac5ce7/geojson?layers=10"
        private const val OSM_REGION = "osm:$HOME_COUNTRY"

        /** Rebuilt weekly by .github/workflows/world.yml from OpenStreetMap; the public servers are often overloaded. */
        private const val WORLD_TILES = "https://raw.githubusercontent.com/kubaam/radar-watch/data/world"
        private const val MAX_AGE_MS = 7 * 24 * 3_600_000L
        private const val BASE_RETRY_MS = 5 * 60_000L
    }
}
