package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WarnDistanceTest {
    /** Distance of the first warning when driving straight north to a camera. */
    private fun firstWarning(warnMeters: Int, mps: Double): Double {
        val engine = AlertEngine().apply { this.warnMeters = warnMeters }
        val camera = SpeedCamera("test", "1", CameraKind.SPOT, 50.0, 14.5)
        var meters = 1_900.0
        var second = 0L
        while (meters > 0) {
            val fix = Fix(50.0 - meters / METERS_PER_DEGREE, 14.5, mps, 0.0, second++ * 1_000)
            engine.onFix(fix, engine.ahead(fix, listOf(camera)))?.let { return it.distance }
            meters -= mps
        }
        error("No warning")
    }

    @Test
    fun `warns at the chosen distance at any speed`() {
        for (meters in AlertEngine.WARN_METERS.filter { it > 0 }) for (mps in listOf(8.0, 14.0, 25.0, 36.0)) {
            // At high speed even the shortest choice leaves about nine seconds.
            val expected = maxOf(meters.toDouble(), AlertEngine.nearMeters(mps))
            assertEquals("$meters m at $mps m/s", expected, firstWarning(meters, mps), mps + 1)
        }
    }

    @Test
    fun `without a choice the distance follows the speed`() {
        assertEquals(350.0, firstWarning(0, 14.0), 15.0)
        assertEquals(900.0, firstWarning(0, 36.0), 37.0)
    }

    @Test
    fun `the limit of a distant camera is not the limit here`() {
        fun at(meters: Double, kind: CameraKind = CameraKind.SPOT) = CameraAhead(SpeedCamera("test", "$kind", kind, 50.0, 14.5, limitKph = 50), meters)
        assertNull(listOf(at(1_900.0)).nearLimitKph(25.0, 0))
        assertEquals(50, listOf(at(600.0)).nearLimitKph(25.0, 0))
        assertEquals("As soon as the chosen distance warns", 50, listOf(at(1_000.0)).nearLimitKph(14.0, 1_000))
        assertNull(listOf(at(200.0, CameraKind.WORKS)).nearLimitKph(25.0, 0))
    }

    @Test
    fun `only a camera kind switched off makes a clear road uncertain`() {
        fun off(vararg types: AlertType) = AlertType.someCamerasOff { if (it in types) AlertLevel.OFF else it.defaultLevel }
        assertFalse(off())
        assertFalse(off(AlertType.JAM, AlertType.GPS))
        assertTrue(off(AlertType.ZONE))
    }
}
