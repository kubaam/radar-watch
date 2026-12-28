package com.ambry.radarwatch.data

import android.content.Context
import android.os.SystemClock
import com.ambry.radarwatch.core.GeoBox
import com.ambry.radarwatch.core.Parsers
import com.ambry.radarwatch.core.SpeedCamera
import com.ambry.radarwatch.core.tileAt
import com.ambry.radarwatch.core.tilesAround
import com.ambry.radarwatch.core.isRefreshDue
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
    /** ETags of the downloads that are in the database. */
    private val tags = context.createDeviceProtectedStorageContext().getSharedPreferences("downloads", Context.MODE_PRIVATE)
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
     * Asks the sources for news, see [isRefreshDue]. Returns messages about what happened, empty when
     * everything was fresh or is waiting for its retry time.
     */
    fun refresh(country: String, position: Pair<Double, Double>?, force: Boolean = false): List<String> {
        val now = System.currentTimeMillis()
        val updates = db.regionUpdates()
        val messages = mutableListOf<String>()

        fun update(region: String, label: String, box: GeoBox? = null, url: String, parse: (String) -> List<SpeedCamera>) {
            val updated = updates[region] ?: 0
            val tag = tags.getString(region, null).takeIf { updated > 0 }
            val due = isRefreshDue(now - updated, tag)
            if (!force && (!due || SystemClock.elapsedRealtime() < (retryAt[region] ?: 0))) return
            messages += try {
                val answer = request(url, tag)
                if (answer == null) {
                    db.confirmRegion(region, now)
                    failures.remove(region)
                    if (force) messages += tr("$label: beze změny", "$label: nothing new")
                    return
                }
                val cameras = parse(answer.text)
                // An empty answer for a region that had data means a broken source, not a camera-free country.
                if (cameras.isEmpty() && box == null) throw IOException(tr("prázdná odpověď", "empty answer"))
                db.replaceRegion(region, cameras, now, Parsers.SOURCE_OSM.takeIf { box != null }, box)
                tags.edit().putString(region, answer.tag).apply()
                failures.remove(region)
                tr("$label: ${cameras.size} radarů", "$label: ${cameras.size} cameras")
            } catch (e: IOException) {
                postpone(region)
                "$label: ${e.message ?: e.javaClass.simpleName}"
            } catch (e: org.json.JSONException) {
                postpone(region)
                tr("$label: neplatná data", "$label: invalid data")
            } catch (e: IllegalStateException) {
                postpone(region)
                "$label: ${e.message}"
            }
        }

        // First, because it holds the most, and a source that does not answer holds up the others.
        for (tile in position?.let { (lat, lon) -> tilesAround(lat, lon) }.orEmpty()) {
            update("$TILE_REGION${tile.name}", "OpenStreetMap ${tile.name}", tile.box, "$WORLD_TILES/${tile.name}.json", Parsers::overpass)
        }
        update("$MAPATLAS_REGION$country", "MapAtlas $country", url = "https://mapatlas.eu/data/camera-index/$country.geojson", parse = Parsers::mapAtlas)
        if (country == HOME_COUNTRY) update(MOST_REGION, tr("Město Most", "City of Most"), url = MOST_DATA, parse = Parsers::most)
        return messages
    }

    /** Whether some source of cameras is stored for this place in [country]. */
    fun covers(country: String, lat: Double, lon: Double): Boolean =
        db.regionUpdates().keys.any { it == "$TILE_REGION${tileAt(lat, lon).name}" || it == "$MAPATLAS_REGION$country" }

    fun lastCheckMs(country: String, position: Pair<Double, Double>?): Long = lastCheckMs(db.regionUpdates(), country, position)

    private fun postpone(region: String) {
        val count = failures.merge(region, 1, Int::plus) ?: 1
        val delay = (BASE_RETRY_MS shl (count - 1).coerceAtMost(5)) + Random.nextLong(BASE_RETRY_MS)
        retryAt[region] = SystemClock.elapsedRealtime() + delay
    }

    private class Answer(val text: String, val tag: String?)

    /** Null when nothing has changed since the download with this [tag]. */
    private fun request(url: String, tag: String?): Answer? {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 90_000
            connection.setRequestProperty("User-Agent", "RadarWatch/1.0 (Android)")
            tag?.let { connection.setRequestProperty("If-None-Match", it) }
            if (connection.responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) return null
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return Answer(connection.inputStream.bufferedReader().use { it.readText() }, connection.getHeaderField("ETag"))
        } finally {
            connection.disconnect()
        }
    }

    private fun asset(name: String): String = assets.open(name).bufferedReader().use { it.readText() }

    companion object {
        const val HOME_COUNTRY = "CZ"
        private const val MAPATLAS_REGION = "mapatlas:"
        private const val TILE_REGION = "osm:tile:"
        private const val MOST_REGION = "most"
        private const val MOST_DATA =
            "https://opendata.mesto-most.cz/api/download/v1/items/05e82cc6b3c8497b8a8abc5101ac5ce7/geojson?layers=10"
        private const val OSM_REGION = "osm:$HOME_COUNTRY"

        /** Rebuilt daily by .github/workflows/world.yml from OpenStreetMap; the public servers are often overloaded. */
        private const val WORLD_TILES = "https://raw.githubusercontent.com/kubaam/radar-watch/data/world"
        private const val BASE_RETRY_MS = 5 * 60_000L

        /**
         * When the cameras around the car were last compared with both big sources, 0 while some come only from the
         * installation. The older time counts, so that a source that answers does not hide one that fails.
         */
        fun lastCheckMs(updates: Map<String, Long>, country: String, position: Pair<Double, Double>?): Long {
            val tile = if (position != null) {
                updates["$TILE_REGION${tileAt(position.first, position.second).name}"]
            } else { // The car was last in the tile that was checked last.
                updates.filterKeys { it.startsWith(TILE_REGION) }.values.maxOrNull()
            }
            // Where MapAtlas has never sent anything, there is only the tile.
            return minOf(tile ?: 0, updates["$MAPATLAS_REGION$country"] ?: Long.MAX_VALUE)
        }
    }
}
