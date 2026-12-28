package com.ambry.radarwatch.core

import kotlin.math.floor

/** One file of cameras made by tools/world_tiles.py. */
data class WorldTile(val name: String, val box: GeoBox)

/** The tile under the car and those it may reach before the next download. */
fun tilesAround(lat: Double, lon: Double): Set<WorldTile> =
    listOf(-REACH_LAT, 0.0, REACH_LAT).flatMap { north -> listOf(-REACH_LON, 0.0, REACH_LON).map { east -> tileAt(lat + north, lon + east) } }.toSet()

/** The tile under the car. */
fun tileAt(lat: Double, lon: Double): WorldTile {
    val south = (floor(lat / TILE_DEGREES).toInt() * TILE_DEGREES).coerceIn(-90, 90 - TILE_DEGREES)
    val west = floor((lon + 180).mod(360.0) / TILE_DEGREES).toInt() * TILE_DEGREES - 180
    return WorldTile("${south}_$west", GeoBox(south.toDouble(), west.toDouble(), south + TILE_DEGREES.toDouble(), west + TILE_DEGREES.toDouble()))
}

private const val TILE_DEGREES = 5
private const val REACH_LAT = 0.7
private const val REACH_LON = 1.0
