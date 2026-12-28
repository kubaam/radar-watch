package com.ambry.radarwatch.data

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.ambry.radarwatch.core.Tile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** OpenStreetMap tiles kept in memory and in the cache folder, which Android empties when space runs out. */
// shortcut: uses the community tile server, which allows light use only; switch to another one for many users
class TileStore(context: Context) {
    private val dir = File(context.cacheDir, "tiles")

    @OptIn(ExperimentalCoroutinesApi::class)
    private val downloads = Dispatchers.IO.limitedParallelism(2)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val images = mutableStateMapOf<Tile, ImageBitmap>()

    /** When a tile may be tried again; the far future while it is loading. */
    private val nextTry = HashMap<Tile, Long>()

    operator fun get(tile: Tile): ImageBitmap? = images[tile]

    /** Loads what is missing in the background. Call on the main thread. */
    fun request(tiles: List<Tile>) {
        val now = SystemClock.elapsedRealtime()
        for (tile in tiles) {
            if (tile in images || now < (nextTry[tile] ?: 0)) continue
            nextTry[tile] = Long.MAX_VALUE
            scope.launch {
                val image = withContext(downloads) { load(tile) }
                nextTry[tile] = SystemClock.elapsedRealtime() + RETRY_MS
                if (image != null) {
                    if (images.size >= MAX_IMAGES) images.clear()
                    images[tile] = image
                    nextTry.remove(tile)
                }
            }
        }
    }

    private fun load(tile: Tile): ImageBitmap? {
        val file = File(dir, "${tile.zoom}_${tile.x}_${tile.y}.png")
        val fresh = System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS
        if (!fresh) {
            try {
                download(tile, file)
            } catch (e: IOException) {
                Log.i(TAG, "Map tile $tile: ${e.message}") // An old copy is still better than nothing.
            }
        }
        val image = BitmapFactory.decodeFile(file.path)
        if (image == null) file.delete() // Damaged by a loss of power, so the next try downloads it again.
        return image?.asImageBitmap()
    }

    private fun download(tile: Tile, file: File) {
        val connection = URL("https://tile.openstreetmap.org/${tile.zoom}/${tile.x}/${tile.y}.png").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", "RadarWatch/1.0 (Android)")
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            dir.mkdirs()
            val part = File(dir, "${file.name}.part")
            connection.inputStream.use { input -> part.outputStream().use(input::copyTo) }
            if (!part.renameTo(file)) throw IOException("Cannot store ${file.name}")
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TAG = "RadarWatch"
        const val MAX_IMAGES = 150
        const val RETRY_MS = 30_000L
        const val MAX_AGE_MS = 30L * 24 * 3_600_000
    }
}
