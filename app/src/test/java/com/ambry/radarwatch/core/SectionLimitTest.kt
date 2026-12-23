package com.ambry.radarwatch.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the warning about speeding may stay silent because a section watches the average. */
class SectionLimitTest {
    private val tracker = SectionTracker()

    /** Drives north through an unpaired gantry, which leaves the section open for kilometres. */
    private fun enter(limit: Int?) {
        val gantry = SpeedCamera("mapatlas", "1", CameraKind.SECTION, 50.0, 14.0, limitKph = limit)
        for (second in 0..20) {
            val lat = 50.0 + (second - 10) * 20 / METERS_PER_DEGREE
            tracker.onFix(Fix(lat, 14.0, 20.0, 0.0, 1_000L * (second + 1)), listOf(gantry))
        }
        assertNotNull(tracker.averageKph)
    }

    @Test
    fun `silent only for the limit of the section`() {
        assertFalse(tracker.watchesLimit(80))
        enter(80)
        assertTrue(tracker.watchesLimit(80))
        assertFalse("turned off into a village", tracker.watchesLimit(50))
        assertFalse(tracker.watchesLimit(null))
    }

    @Test
    fun `a section without a limit cannot replace the warning`() {
        enter(null)
        assertFalse(tracker.watchesLimit(50))
        assertFalse(tracker.watchesLimit(null))
    }
}
