package com.ambry.radarwatch.core

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos

/** Reads the file with Czech roads packed by tools/make_limits.py, which also describes the format. */
class RoadFile(file: ByteBuffer) {
    val data: ByteBuffer = file.asReadOnlyBuffer()
    val rows = data.getInt(4)
    val columns = data.getInt(8)
    val south = data.getInt(12)
    val west = data.getInt(16)
    val cellLat = data.getInt(20)
    val cellLon = data.getInt(24)

    init {
        require(data.getInt(0) == MAGIC) { "Not a file with roads" }
    }

    /** Calls [visit] with the limits in both directions, the kind, the offset of the first point and the point count. */
    inline fun lines(row: Int, column: Int, visit: (along: Int, against: Int, kind: Int, at: Int, points: Int) -> Unit) {
        if (row !in 0 until rows || column !in 0 until columns) return
        val index = HEADER_BYTES + (row * columns + column) * 4
        var at = data.getInt(index)
        val end = data.getInt(index + 4)
        while (at < end) {
            val points = data.get(at + 3).toInt() and 0xFF
            visit(data.get(at).toInt() and 0xFF, data.get(at + 1).toInt() and 0xFF, data.get(at + 2).toInt(), at + LINE_BYTES, points)
            at += LINE_BYTES + points * 4
        }
    }

    /** Roads of one cell ready for drawing. */
    fun cell(row: Int, column: Int): RoadCell {
        val lat = (south + row * cellLat) / UNITS
        val east = METERS * cos((lat + cellLat / UNITS / 2) * PI / 180)
        val counts = IntArray(KINDS)
        lines(row, column) { _, _, kind, _, points -> counts[kind] += (points - 1) * 4 }
        val segments = Array(KINDS) { FloatArray(counts[it]) }
        counts.fill(0)
        lines(row, column) { _, _, kind, at, points ->
            val into = segments[kind]
            for (i in 0 until points - 1) {
                val p = at + i * 4
                val n = counts[kind]
                into[n] = (data.getShort(p + 2) * east).toFloat()
                into[n + 1] = (data.getShort(p) * -METERS).toFloat()
                into[n + 2] = (data.getShort(p + 6) * east).toFloat()
                into[n + 3] = (data.getShort(p + 4) * -METERS).toFloat()
                counts[kind] = n + 4
            }
        }
        return RoadCell(lat, (west + column * cellLon) / UNITS, segments)
    }

    /** Rows and columns of cells within [meters] of a place, which may lie outside of the file. */
    fun cellsAround(lat: Double, lon: Double, meters: Double): List<Pair<Int, Int>> {
        val dLat = meters / METERS
        val dLon = dLat / cos(lat * PI / 180)
        fun row(units: Double) = Math.floorDiv(units.toInt() - south, cellLat)
        fun column(units: Double) = Math.floorDiv(units.toInt() - west, cellLon)
        val within = mutableListOf<Pair<Int, Int>>()
        for (r in row(lat * UNITS - dLat)..row(lat * UNITS + dLat)) {
            for (c in column(lon * UNITS - dLon)..column(lon * UNITS + dLon)) {
                if (r in 0 until rows && c in 0 until columns) within += r to c
            }
        }
        return within
    }

    companion object {
        /** Motorway, trunk, primary, secondary, tertiary with all slip roads, everything smaller. */
        const val KINDS = 6
        const val HEADER_BYTES = 28
        const val LINE_BYTES = 4
        const val UNITS = 1e5
        const val METERS = METERS_PER_DEGREE / UNITS
        private const val MAGIC = 0x52574C32
    }
}

/**
 * [segments] hold x1, y1, x2, y2 in metres to the east and to the south of the south-west corner, one array for
 * each kind of road.
 */
class RoadCell(val lat: Double, val lon: Double, val segments: Array<FloatArray>)
