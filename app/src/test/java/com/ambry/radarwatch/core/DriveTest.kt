package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Replays synthetic drives, one fix per second, heading north unless said otherwise. */
class DriveTest {
    private val lat0 = 50.0
    private val lon0 = 14.0

    private fun north(meters: Double) = lat0 + meters / METERS_PER_DEGREE

    private fun camera(
        meters: Double, ref: String = "a", travel: Int? = 0, eitherWay: Boolean = false, limit: Int? = 50,
        kind: CameraKind = CameraKind.SPOT, endMeters: Double? = null, source: String = "osm", lon: Double = lon0,
    ) = SpeedCamera(source, ref, kind, north(meters), lon, limit, travel, eitherWay, endMeters?.let { GeoPoint(north(it), lon0) })

    private fun drive(from: Double, to: Double, kph: Double, startMs: Long = 0): List<Fix> {
        val step = kph / 3.6
        val count = (kotlin.math.abs(to - from) / step).toInt()
        val sign = if (to > from) 1 else -1
        return List(count) {
            Fix(north(from + sign * it * step), lon0, step, if (sign > 0) 0.0 else 180.0, startMs + it * 1000L)
        }
    }

    private fun alerts(fixes: List<Fix>, cameras: List<SpeedCamera>): List<CameraAlert> {
        val engine = AlertEngine()
        return fixes.mapNotNull { engine.onFix(it, engine.ahead(it, cameras)) }
    }

    private fun sections(fixes: List<Fix>, cameras: List<SpeedCamera>): List<SectionEvent> {
        val tracker = SectionTracker()
        return fixes.mapNotNull { tracker.onFix(it, cameras) }
    }

    @Test
    fun `warns once at legal speed and early enough`() {
        val alerts = alerts(drive(0.0, 3000.0, 50.0), listOf(camera(2000.0)))
        assertEquals(1, alerts.size)
        assertEquals(CameraAlert.Stage.FAR, alerts[0].stage)
        assertTrue("${alerts[0].distance}", alerts[0].distance in 320.0..350.0)
    }

    @Test
    fun `warns again close by when speeding`() {
        val alerts = alerts(drive(0.0, 3000.0, 90.0), listOf(camera(2000.0)))
        assertEquals(listOf(CameraAlert.Stage.FAR, CameraAlert.Stage.NEAR), alerts.map { it.stage })
        assertTrue(alerts.all { it.speeding })
    }

    @Test
    fun `speeding up close to the camera brings one more warning`() {
        val legal = drive(0.0, 1910.0, 50.0)
        val fast = drive(1910.0, 3000.0, 70.0, startMs = legal.last().timeMs + 1000)
        val alerts = alerts(legal + fast, listOf(camera(2000.0)))
        assertEquals(listOf(false, true), alerts.map { it.speeding })
    }

    @Test
    fun `a patrol beside a camera is told as well, in either order`() {
        for (patrolAt in listOf(1920.0, 2080.0)) {
            val both = listOf(camera(2000.0), camera(patrolAt, ref = "p", kind = CameraKind.PATROL, travel = null, limit = null))
            assertEquals(setOf(CameraKind.SPOT, CameraKind.PATROL), alerts(drive(0.0, 3000.0, 50.0), both).map { it.camera.kind }.toSet())
        }
    }

    @Test
    fun `ignores a camera for the opposite direction`() {
        assertTrue(alerts(drive(3000.0, 0.0, 50.0), listOf(camera(2000.0, travel = 0))).isEmpty())
    }

    @Test
    fun `an axis-only direction warns both ways but not across`() {
        val along = listOf(camera(2000.0, travel = 180, eitherWay = true))
        assertEquals(1, alerts(drive(0.0, 3000.0, 50.0), along).size)
        assertEquals(1, alerts(drive(3000.0, 0.0, 50.0), along).size)
        val aside = lon0 + 60 / (METERS_PER_DEGREE * 0.6428)
        assertTrue(alerts(drive(0.0, 3000.0, 50.0), listOf(camera(2000.0, travel = 90, eitherWay = true, lon = aside))).isEmpty())
    }

    @Test
    fun `the same device from two databases warns once`() {
        val both = listOf(camera(2000.0), camera(2030.0, ref = "b", source = "mapatlas", eitherWay = true))
        assertEquals(1, alerts(drive(0.0, 3000.0, 50.0), both).size)
    }

    @Test
    fun `covered cameras are silent, others are not`() {
        val engine = AlertEngine()
        val cameras = listOf(camera(2000.0, kind = CameraKind.SECTION), camera(2500.0, ref = "b"))
        val alerts = drive(0.0, 3000.0, 50.0).mapNotNull { fix -> engine.onFix(fix, engine.ahead(fix, cameras)) { it.kind == CameraKind.SECTION } }
        assertEquals(listOf(CameraKind.SPOT), alerts.map { it.camera.kind })
    }

    @Test
    fun `a camera on a parallel road is ignored`() {
        val side = lon0 + 400 / (METERS_PER_DEGREE * 0.6428)
        assertTrue(alerts(drive(0.0, 3000.0, 50.0), listOf(camera(2000.0, lon = side, travel = null))).isEmpty())
    }

    @Test
    fun `warns again on the next pass`() {
        val there = drive(0.0, 6000.0, 90.0)
        val cameras = listOf(camera(1500.0, travel = null, limit = 90))
        val back = drive(6000.0, 0.0, 90.0, startMs = there.last().timeMs + 1000)
        assertEquals(2, alerts(there + back, cameras).size)
    }

    @Test
    fun `warns again after a U-turn just behind the camera`() {
        val there = drive(0.0, 2800.0, 50.0)
        val back = drive(2800.0, 0.0, 50.0, startMs = there.last().timeMs + 1000)
        assertEquals(2, alerts(there + back, listOf(camera(2000.0, eitherWay = true))).size)
    }

    @Test
    fun `the third pass within minutes is a new one, a queue is not`() {
        val cameras = listOf(camera(2000.0, limit = null))
        val north = drive(1000.0, 3000.0, 60.0)
        val south = drive(3000.0, 1000.0, 60.0, startMs = north.last().timeMs + 1000)
        val again = drive(1000.0, 3000.0, 60.0, startMs = south.last().timeMs + 1000)
        val engine = AlertEngine()
        val alerted = (north + south + again).filter { engine.onFix(it, engine.ahead(it, cameras)) != null }
        assertTrue(alerted.any { it.timeMs >= again.first().timeMs })

        val queue = List(120) { Fix(north(1900.0), lon0, 0.0, null, north.first().timeMs + 1_000_000 + it * 1000L) }
        val arrival = drive(1000.0, 1900.0, 60.0, startMs = queue.first().timeMs - 60_000)
        val leaving = drive(1900.0, 2500.0, 60.0, startMs = queue.last().timeMs + 1000)
        assertEquals("far and near, nothing more after the wait", 2, alerts(arrival + queue + leaving, cameras).size)
    }

    @Test
    fun `turning off a section does not hide the next one`() {
        val left = camera(500.0, ref = "left", kind = CameraKind.SECTION).copy(end = GeoPoint(north(1200.0), lon0 + 0.01))
        val next = camera(4000.0, ref = "next", kind = CameraKind.SECTION, endMeters = 5000.0)
        val events = sections(drive(0.0, 6000.0, 50.0), listOf(left, next))
        assertEquals(listOf(SectionEvent.Started, SectionEvent.Started), events.dropLast(1))
        assertTrue(events.last() is SectionEvent.Ended)
    }

    @Test
    fun `measures two sections that share a gantry`() {
        val first = camera(500.0, ref = "1", kind = CameraKind.SECTION, endMeters = 1500.0)
        val second = camera(1510.0, ref = "2", kind = CameraKind.SECTION, endMeters = 2500.0)
        val events = sections(drive(0.0, 4000.0, 50.0), listOf(first, second))
        assertEquals(2, events.filterIsInstance<SectionEvent.Ended>().size)
    }

    @Test
    fun `knows a section with a known end`() {
        val events = sections(drive(0.0, 3000.0, 60.0), listOf(camera(500.0, kind = CameraKind.SECTION, endMeters = 1500.0)))
        assertEquals(listOf(SectionEvent.Started, SectionEvent.Ended), events)
    }

    @Test
    fun `closes the shortest real section`() {
        val events = sections(drive(0.0, 3000.0, 50.0), listOf(camera(500.0, kind = CameraKind.SECTION, endMeters = 603.0)))
        assertEquals(2, events.size)
        assertTrue(events.last() is SectionEvent.Ended)
    }

    @Test
    fun `pairs unpaired gantries`() {
        val gantries = listOf(500.0, 1500.0).map { camera(it, ref = "$it", kind = CameraKind.SECTION, eitherWay = true) }
        val events = sections(drive(0.0, 3000.0, 50.0), gantries)
        assertEquals(2, events.size)
    }

    @Test
    fun `one section known to both databases is measured once`() {
        for (offset in listOf(-30.0, 30.0)) {
            val cameras = listOf(
                camera(500.0, ref = "r", kind = CameraKind.SECTION, endMeters = 1500.0),
                camera(500.0 + offset, ref = "m1", kind = CameraKind.SECTION, eitherWay = true, source = "mapatlas"),
                camera(1500.0 + offset, ref = "m2", kind = CameraKind.SECTION, eitherWay = true, source = "mapatlas"),
            )
            val events = sections(drive(0.0, 3000.0, 50.0), cameras)
            assertEquals("offset $offset: $events", 2, events.size)
        }
    }

    @Test
    fun `a long tunnel ends only a section without a known end`() {
        fun through(endMeters: Double?, tunnel: ClosedFloatingPointRange<Double>) =
            sections(drive(0.0, 6000.0, 60.0).filter { distanceMeters(lat0, lon0, it.lat, it.lon) !in tunnel }, listOf(camera(500.0, kind = CameraKind.SECTION, endMeters = endMeters)))
        val both = listOf(SectionEvent.Started, SectionEvent.Ended)
        assertEquals("120 s without GPS inside", both, through(4000.0, 1000.0..3000.0))
        assertEquals("the end is in the tunnel", both, through(2500.0, 1000.0..3000.0))
        assertEquals(listOf<SectionEvent>(SectionEvent.Started), through(null, 1000.0..3000.0))
    }

    @Test
    fun `parking inside a section ends it, so that another one is announced`() {
        val left = camera(500.0, ref = "left", kind = CameraKind.SECTION, endMeters = 4000.0)
        val next = camera(2000.0, ref = "next", kind = CameraKind.SECTION, endMeters = 2500.0)
        val tracker = SectionTracker()
        drive(0.0, 1000.0, 50.0).forEach { tracker.onFix(it, listOf(left, next)) }
        assertTrue(tracker.isInside)
        tracker.reset()
        assertEquals(null, tracker.limitKph)
        val events = drive(1000.0, 3000.0, 50.0, startMs = 400_000).mapNotNull { tracker.onFix(it, listOf(left, next)) }
        assertEquals(listOf(SectionEvent.Started, SectionEvent.Ended), events)
    }

    @Test
    fun `motorway speed still detects gantries`() {
        val cameras = listOf(camera(500.0, kind = CameraKind.SECTION, endMeters = 3500.0, limit = 130))
        assertEquals(2, sections(drive(0.0, 5000.0, 130.0), cameras).size)
    }

    @Test
    fun `leaving a section early ends it silently`() {
        val events = sections(drive(0.0, 20_000.0, 50.0), listOf(camera(500.0, kind = CameraKind.SECTION, endMeters = 1500.0).copy(end = GeoPoint(north(1500.0), lon0 + 0.1))))
        assertEquals(listOf<SectionEvent>(SectionEvent.Started), events)
    }

    @Test
    fun `an estimated position moves with the car and expires`() {
        val fix = Fix(lat0, lon0, 20.0, 90.0, 1_000)
        val later = fix.continuedTo(6_000)!!
        assertEquals(100.0, distanceMeters(lat0, lon0, later.lat, later.lon), 0.5)
        assertEquals(90.0, bearingDegrees(lat0, lon0, later.lat, later.lon), 0.5)
        assertTrue(later.estimated)
        assertNull(fix.continuedTo(40_000))
        assertNull(fix.copy(bearing = null).continuedTo(6_000))
    }

    @Test
    fun `derives speed and bearing when the receiver gives none`() {
        val filter = FixFilter()
        var fix: Fix? = null
        for (second in 0..10) fix = filter.accept(north(second * 20.0), lon0, 1000L + second * 1000L, 5.0, null, null)
        assertEquals(72.0, fix!!.speedKph, 1.0)
        assertEquals(0.0, angleBetween(fix.bearing!!, 0.0), 1.0)
    }

    @Test
    fun `drops inaccurate, repeated and impossible positions`() {
        val filter = FixFilter()
        assertNull(filter.accept(lat0, lon0, 1000, 200.0, null, null))
        assertNotNull(filter.accept(lat0, lon0, 1000, 5.0, null, null))
        assertNull(filter.accept(lat0, lon0, 1000, 5.0, null, null))
        assertNull(filter.accept(north(5000.0), lon0, 2000, 5.0, null, null))
    }

    @Test
    fun `bearing maths wraps around north`() {
        assertEquals(20.0, angleBetween(350.0, 10.0), 1e-9)
        assertEquals(180.0, angleBetween(0.0, 180.0), 1e-9)
        assertEquals(270.0, bearingDegrees(50.0, 14.0, 50.0, 13.9), 0.1)
        assertEquals(111_195.0, distanceMeters(50.0, 14.0, 51.0, 14.0), 1.0)
    }
}
