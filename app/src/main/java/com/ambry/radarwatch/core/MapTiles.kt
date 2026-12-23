package com.ambry.radarwatch.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.sin
import kotlin.math.tan

data class Tile(val zoom: Int, val x: Int, val y: Int)

/** [left] and [top] are pixels from the car on a north-up map. */
data class PlacedTile(val tile: Tile, val left: Double, val top: Double)

/** Map tiles that cover a view turned so that [heading] points up. */
class MapView(lat: Double, lon: Double, heading: Double, private val pxPerMeter: Double, density: Double) {
    private val metersPerTileAtZoom0 = EARTH_CIRCUMFERENCE * cos(lat * PI / 180)

    /** Tiles are drawn about [density] times larger than they are, so that labels stay readable. */
    private val zoom = floor(log2(metersPerTileAtZoom0 * pxPerMeter / (TILE_PX * density)) + 0.5).toInt().coerceIn(3, MAX_ZOOM)
    private val count = 1 shl zoom
    private val x = (lon + 180) / 360 * count
    private val y = (1 - asinh(tan(lat * PI / 180)) / PI) / 2 * count
    private val angle = heading * PI / 180
    val tilePx: Double = metersPerTileAtZoom0 / count * pxPerMeter

    /** [aheadPx], [behindPx] and [sidePx] are distances from the car to the edges of the view. */
    fun tiles(aheadPx: Double, behindPx: Double, sidePx: Double): List<PlacedTile> {
        val reach = (maxOf(aheadPx, behindPx) + sidePx) / tilePx
        val margin = tilePx * HALF_DIAGONAL
        val placed = mutableListOf<PlacedTile>()
        for (row in floor(y - reach).toInt()..floor(y + reach).toInt()) {
            if (row !in 0 until count) continue
            for (column in floor(x - reach).toInt()..floor(x + reach).toInt()) {
                val left = (column - x) * tilePx
                val top = (row - y) * tilePx
                val east = left + tilePx / 2
                val north = -(top + tilePx / 2)
                val ahead = east * sin(angle) + north * cos(angle)
                val side = east * cos(angle) - north * sin(angle)
                if (ahead > aheadPx + margin || ahead < -behindPx - margin || abs(side) > sidePx + margin) continue
                placed += PlacedTile(Tile(zoom, column.mod(count), row), left, top)
            }
        }
        return placed
    }

    private companion object {
        const val EARTH_CIRCUMFERENCE = 40_075_016.686
        const val TILE_PX = 256
        const val MAX_ZOOM = 17
        const val HALF_DIAGONAL = 0.7072
    }
}
