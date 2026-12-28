package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/** A road to the north, from which another one forks off to the north-east after 300 metres. Places are metres north and east. */
class RoadAheadTest {
    private val lat0 = 50.0
    private val lon0 = 14.0
    private val roads = RoadAhead(file(listOf(-500 to 0, 1_500 to 0), listOf(300 to 0, 1_300 to 600)))
    private val engine = AlertEngine()

    private fun lat(north: Number) = lat0 + north.toDouble() / METERS_PER_DEGREE
    private fun lon(east: Number) = lon0 + east.toDouble() / METERS_PER_DEGREE / cos(lat0 * PI / 180)
    private fun fix(north: Number, east: Number, heading: Double) = Fix(lat(north), lon(east), 14.0, heading, 1_000)
    private fun camera(north: Number, east: Number, travel: Int? = null, eitherWay: Boolean = false) =
        SpeedCamera("osm", "$north,$east", CameraKind.SPOT, lat(north), lon(east), 50, travel, eitherWay)

    private fun file(vararg lines: List<Pair<Int, Int>>): RoadFile {
        // One cell that starts south-west of everything here.
        val south = 4_999_000
        val west = 1_399_000
        val bytes = ByteBuffer.allocate(28 + 8 + lines.sumOf { 4 + it.size * 4 })
        for (value in listOf(0x52574C32, 1, 1, south, west, 4_000, 6_000, 36, bytes.capacity())) bytes.putInt(value)
        for (line in lines) {
            for (value in listOf(50, 50, 3, line.size)) bytes.put(value.toByte())
            for ((north, east) in line) {
                bytes.putShort(((lat(north) * 1e5).roundToInt() - south).toShort())
                bytes.putShort(((lon(east) * 1e5).roundToInt() - west).toShort())
            }
        }
        return RoadFile(bytes)
    }

    @Test
    fun `after a turn the cameras of the old road are forgotten`() {
        val old = camera(450, 0)
        val new = camera(600, 180)
        val cameras = listOf(old, new)
        assertTrue(old in engine.ahead(fix(200, 0, 0.0), cameras, roads).map { it.camera })
        val turned = fix(350, 30, 31.0)
        assertTrue("without the roads it would stay", old in engine.ahead(turned, cameras).map { it.camera })
        assertEquals(listOf(new), engine.ahead(turned, cameras, roads).map { it.camera })
    }

    @Test
    fun `without GPS the car follows the bends of a known road`() {
        val tunnel = RoadAhead(file(listOf(0 to 0, 300 to 0, 600 to 500)))
        val start = fix(100, 0, 0.0)
        val later = tunnel.continued(start, start.timeMs + 40_000)!! // 560 m, of which 200 m to the bend.
        assertEquals(0.0, distanceMeters(lat(485), lon(309), later.lat, later.lon), 5.0)
        assertEquals(59.0, later.bearing!!, 2.0)
        assertTrue("so that the road still filters the cameras", !later.estimated)
        assertNull("too long", tunnel.continued(start, start.timeMs + 91_000))
        assertNull("off the map", tunnel.continued(fix(100, 200, 0.0), start.timeMs + 5_000))
        assertNull("the road ends", tunnel.continued(start, start.timeMs + 80_000))
    }

    @Test
    fun `a report placed before a turn moves to the road the driver took`() {
        val board = PatrolBoard()
        fun report(from: Fix, meters: Double) =
            roads.placeAhead(from, meters)!!.at.let { Patrol(CameraKind.REPORTED, it.lat, it.lon, from.timeMs) }.also { board.add(it, from.timeMs) }
        val first = report(fix(0, 0, 0.0), 1_000.0)
        assertEquals(0.0, distanceMeters(lat(1_000), lon(0), first.lat, first.lon), 5.0)
        assertTrue(board.remove(first))
        val second = report(fix(600, 180, 31.0), 290.0)
        assertEquals(listOf(second.toCamera()), board.cameras(1_000))
        assertEquals(0.0, distanceMeters(lat(849), lon(329), second.lat, second.lon), 10.0)
    }

    @Test
    fun `tells the side of the road as the driver sees it`() {
        val camera = camera(600, 12)
        assertEquals(Side.RIGHT, engine.ahead(fix(100, 0, 0.0), listOf(camera), roads).single().side)
        assertEquals(Side.LEFT, engine.ahead(fix(900, 0, 180.0), listOf(camera), roads).single().side)
        assertNull(engine.ahead(fix(100, 0, 0.0), listOf(camera(600, 1)), roads).single().side)
        // Around the corner the side counts on that road.
        assertEquals(Side.RIGHT, roads.reach(fix(100, 0, 0.0), listOf(camera(595, 189)))!!.values.single()!!.side)
    }

    @Test
    fun `unknown roads silence nothing`() {
        assertNull(roads.reach(fix(100, 300, 0.0), listOf(camera(600, 0))))
        assertEquals(1, engine.ahead(fix(100, 0, 0.0), listOf(camera(600, 60)), roads).size)
    }

    @Test
    fun `a report is placed along the road`() {
        val place = roads.placeAhead(fix(100, 3, 5.0), 400.0)!!.at
        assertEquals(0.0, distanceMeters(place.lat, place.lon, lat(500), lon(0)), 5.0)
        val beyond = roads.placeAhead(fix(1_400, 0, 0.0), 400.0)!!.at
        assertEquals(0.0, distanceMeters(beyond.lat, beyond.lon, lat(1_800), lon(0)), 8.0)
        assertNull(roads.placeAhead(fix(100, 0, 0.0).copy(bearing = null), 400.0))
    }

    @Test
    fun `claims a direction only when the data say so`() {
        val mine = camera(600, 5, travel = 0)
        val opposite = camera(610, -5, travel = 180)
        val axis = camera(600, 0, travel = 0, eitherWay = true)
        assertEquals(Measured.THIS_WAY, Measured.of(mine, 0.0, listOf(mine, axis)))
        assertEquals(Measured.BOTH_WAYS, Measured.of(mine, 0.0, listOf(mine, opposite)))
        assertEquals(Measured.UNKNOWN, Measured.of(axis, 0.0, listOf(axis)))
        assertEquals(Measured.UNKNOWN, Measured.of(axis, 0.0, listOf(axis, opposite)))
    }

    @Test
    fun `what the navigation has said is not repeated at once`() {
        val patrol = camera(400, 0)
        val fix = fix(100, 0, 0.0)
        engine.alreadyTold(fix, patrol)
        assertNull(engine.onFix(fix, engine.ahead(fix, listOf(patrol), roads)))
    }

    @Test
    fun `one device from more sources is shown once with all that is known`() {
        val near = SpeedCamera("mapatlas", "1", CameraKind.SPOT, lat(590), lon(0), null, 0, true)
        val exact = SpeedCamera("osm", "2", CameraKind.SIGNAL, lat(600), lon(12), 50, 0)
        val patrol = SpeedCamera("live", "3", CameraKind.PATROL, lat(600), lon(0))
        val all = listOf(near, exact, patrol)
        assertEquals(listOf(exact, patrol), oneForEachDevice(all).sortedBy { it.source != "osm" })
        val ahead = engine.ahead(fix(100, 0, 0.0), all, roads)
        assertEquals(listOf(CameraKind.SPOT, CameraKind.PATROL), ahead.map { it.camera.kind })
        val device = ahead.first()
        assertEquals(near.id, device.camera.id)
        assertEquals(50, device.camera.limitKph)
        assertEquals(Side.RIGHT, device.side)
        assertEquals(Measured.THIS_WAY, device.measured)
    }

    @Test
    fun `a gantry known also as a speed camera is told as the start of a section`() {
        val spot = SpeedCamera("osm", "1", CameraKind.SPOT, lat(590), lon(0), 50, 0)
        val gantry = SpeedCamera("mapatlas", "2", CameraKind.SECTION, lat(600), lon(0), null, 0, true)
        val fix = fix(300, 0, 0.0)
        val ahead = engine.ahead(fix, listOf(spot, gantry), roads)
        val told = engine.onFix(fix, ahead)!!.camera
        assertEquals(CameraKind.SECTION to 50, told.kind to told.limitKph)
        assertEquals("the closer record gives the distance", 290.0, ahead.single().distance, 2.0)
    }

    @Test
    fun `a speed camera inside a section is not silenced by a gantry beside it`() {
        val spot = SpeedCamera("osm", "1", CameraKind.SPOT, lat(590), lon(0), 50, 0)
        val gantry = SpeedCamera("mapatlas", "2", CameraKind.SECTION, lat(600), lon(0), null, 0, true)
        val fix = fix(300, 0, 0.0)
        val inside = { camera: SpeedCamera -> camera.kind == CameraKind.SECTION }
        assertNotNull(engine.onFix(fix, engine.ahead(fix, listOf(spot, gantry), roads), inside))
        assertNull(AlertEngine().run { onFix(fix, ahead(fix, listOf(gantry), roads), inside) })
    }

    @Test
    fun `the end of a section survives joining`() {
        val end = GeoPoint(lat(1_400), lon(0))
        val gantry = SpeedCamera("mapatlas", "1", CameraKind.SECTION, lat(590), lon(0), 80, 0, true)
        val start = SpeedCamera("osm", "2", CameraKind.SECTION, lat(600), lon(0), 80, 0, end = end)
        assertEquals(end, engine.ahead(fix(100, 0, 0.0), listOf(gantry, start), roads).single().camera.end)
    }

    @Test
    fun `a patrol never silences a fixed camera at the same place`() {
        val patrol = SpeedCamera("live", "3", CameraKind.PATROL, lat(400), lon(0))
        val fixed = SpeedCamera("osm", "1", CameraKind.SPOT, lat(410), lon(0), 50, 0)
        val fix = fix(100, 0, 0.0)
        engine.alreadyTold(fix, patrol)
        assertEquals(fixed.id, engine.onFix(fix, engine.ahead(fix, listOf(patrol, fixed), roads))?.camera?.id)
    }

    @Test
    fun `what was told at a longer distance is not repeated either`() {
        val patrol = camera(800, 0)
        val fix = fix(100, 0, 0.0)
        engine.warnMeters = 1_000
        engine.alreadyTold(fix, patrol)
        assertNull(engine.onFix(fix, engine.ahead(fix, listOf(patrol), roads)))
    }
}
