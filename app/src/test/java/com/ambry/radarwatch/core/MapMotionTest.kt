package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot

class MapMotionTest {
    private fun fix(meters: Double, heading: Double? = 0.0, mps: Double = 25.0) =
        Fix(50.0 + meters / METERS_PER_DEGREE, 14.0, mps, heading, timeMs = 0)

    @Test
    fun `moves evenly although positions come once a second and are noisy`() {
        val motion = MapMotion()
        val noise = listOf(0.0, 3.0, -2.0, 2.0, -3.0, 1.0, 0.0)
        val shown = mutableListOf<Double>()
        for (ms in 0L until 7_000L step 33) {
            if (ms % 1_000 < 33) motion.onFix(fix(25.0 * ms / 1000 + noise[(ms / 1000).toInt()]), ms)
            shown += (motion.at(ms)!!.lat - 50) * METERS_PER_DEGREE
        }
        val steps = shown.zipWithNext { a, b -> b - a }
        // An even step is 0.8 m; without smoothing one step in thirty would be 25 m.
        assertTrue("${steps.min()}..${steps.max()}", steps.all { it in 0.2..1.6 })
        assertEquals(25.0 * 6.996, shown.last(), 5.0)
    }

    @Test
    fun `turns over north the short way`() {
        val motion = MapMotion()
        motion.onFix(fix(0.0, heading = 350.0), 0)
        motion.onFix(fix(25.0, heading = 10.0), 1_000)
        val headings = (1_000L..3_000L step 100).map { motion.at(it)!!.heading }
        assertTrue("$headings", headings.all { it >= 349 || it <= 11 })
        assertEquals(10.0, headings.last(), 1.0)
    }

    @Test
    fun `stands still when the car does and keeps the direction`() {
        val motion = MapMotion()
        assertNull(motion.at(0))
        assertFalse(motion.moving(0))
        motion.onFix(fix(0.0, heading = 90.0), 0)
        motion.onFix(fix(0.0, heading = null, mps = 0.0), 1_000)
        assertEquals(90.0, motion.at(9_000)!!.heading, 0.1)
        assertEquals(motion.at(8_000)!!.lon, motion.at(9_000)!!.lon, 1e-7)
        assertFalse(motion.moving(9_000))
    }

    @Test
    fun `jumps to a distant place at once`() {
        val motion = MapMotion()
        motion.onFix(fix(0.0), 0)
        motion.onFix(fix(5_000.0), 1_000)
        assertEquals(fix(5_000.0).lat, motion.at(1_000)!!.lat, 1e-9)
    }

    @Test
    fun `draws roads where they are`() {
        val roads = RoadFile(ByteBuffer.wrap(File("src/main/assets/limits_cz.bin").readBytes()))
        // The motorway D1 near Průhonice.
        val lat = 49.9925
        val lon = 14.5710
        val cells = roads.cellsAround(lat, lon, 1_500.0).map { (row, column) -> roads.cell(row, column) }
        val nearest = cells.minOf { cell ->
            val x = (lon - cell.lon) * METERS_PER_DEGREE * kotlin.math.cos(lat * Math.PI / 180)
            val y = -(lat - cell.lat) * METERS_PER_DEGREE
            cell.segments[0].toList().chunked(4).minOfOrNull { (x1, y1, x2, y2) ->
                hypot((x1 + x2) / 2 - x, (y1 + y2) / 2 - y) - hypot(abs(x2 - x1).toDouble(), abs(y2 - y1).toDouble()) / 2
            } ?: Double.MAX_VALUE
        }
        assertTrue("$nearest m", nearest < 1_500)
        assertTrue(roads.cellsAround(40.0, 2.0, 1_000.0).isEmpty())
    }
}
