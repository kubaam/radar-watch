package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TripMeterTest {
    private val meter = TripMeter()
    private var time = 1_000L
    private var lat = 50.0

    private fun drive(seconds: Int, mps: Double) = repeat(seconds) {
        time += 1_000
        lat += mps / METERS_PER_DEGREE
        meter.onFix(Fix(lat, 14.0, mps, 0.0, time))
    }

    @Test
    fun `distance, time and average`() {
        drive(1, 20.0)
        drive(100, 20.0)
        drive(60, 0.0) // Traffic lights count into the time.
        drive(100, 30.0)
        drive(200, 0.0) // Parked, so this does not.
        val trip = meter.finish()!!
        assertEquals(5_000.0, trip.meters, 60.0)
        assertEquals(260_000L, trip.durationMs)
        assertEquals("Jízda 5,0 km za 4 min, průměr 69 km/h", trip.text())
    }

    @Test
    fun `a tunnel is measured by its ends`() {
        drive(60, 25.0)
        time += 60_000
        lat += 1_500 / METERS_PER_DEGREE
        drive(60, 25.0)
        assertEquals(4_500.0, meter.finish()!!.meters, 60.0)
    }

    @Test
    fun `a jump of GPS is not a ride`() {
        drive(60, 25.0)
        time += 20_000
        lat += 0.1
        drive(60, 25.0)
        assertEquals(3_000.0, meter.finish()!!.meters, 60.0)
    }

    @Test
    fun `one camera from two databases is one`() {
        drive(60, 20.0)
        val camera = SpeedCamera("osm", "1", CameraKind.SPOT, 50.0, 14.0)
        meter.onWarning(camera)
        meter.onWarning(camera.copy(source = "mapatlas", lat = 50.0003))
        meter.onWarning(camera.copy(ref = "2", lat = 50.1))
        assertEquals(2, meter.finish()!!.cameras)
    }

    @Test
    fun `short trips are dropped and the next one starts from zero`() {
        assertNull(meter.finish())
        drive(10, 10.0)
        assertNull(meter.finish())
        time += 3_600_000
        lat += 1.0
        drive(101, 10.0)
        val trip = meter.finish()!!
        assertEquals(1_000.0, trip.meters, 20.0)
        assertEquals(100_000L, trip.durationMs)
    }

    @Test
    fun `long trips are told in hours`() {
        assertEquals("Jízda 210,5 km za 2 h 5 min, průměr 101 km/h, radarů 3", TripSummary(210_460.0, 7_500_000, 3).text())
    }
}
