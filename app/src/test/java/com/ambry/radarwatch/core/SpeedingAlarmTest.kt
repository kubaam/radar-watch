package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedingAlarmTest {
    /** Seconds at which the alarm sounds for one (speed, limit) pair per second. */
    private fun alarms(margin: Int, ride: List<Pair<Int, Int?>>): List<Int> {
        val alarm = SpeedingAlarm()
        return ride.indices.filter { second ->
            val (kph, limit) = ride[second]
            alarm.onFix(Fix(50.0, 14.0, kph / 3.6, 0.0, timeMs = second * 1_000L), limit, margin)
        }
    }

    private fun seconds(count: Int, kph: Int, limit: Int?) = List(count) { kph to limit }

    @Test
    fun `speaks once after five seconds over the margin`() {
        assertEquals(listOf(5), alarms(10, seconds(60, 65, 50)))
        assertEquals(emptyList<Int>(), alarms(10, seconds(60, 59, 50)))
        assertEquals(emptyList<Int>(), alarms(10, seconds(5, 65, 50) + seconds(60, 50, 50)))
    }

    @Test
    fun `speaks again only after slowing down or a new limit`() {
        assertEquals(listOf(5), alarms(10, seconds(10, 65, 50) + seconds(10, 55, 50) + seconds(10, 65, 50)))
        assertEquals(listOf(5, 25), alarms(10, seconds(10, 65, 50) + seconds(10, 50, 50) + seconds(10, 65, 50)))
        assertEquals(listOf(5, 15), alarms(10, seconds(10, 105, 90) + seconds(10, 105, 50)))
    }

    @Test
    fun `a limit lost for a moment is still the same one`() {
        assertEquals(listOf(5), alarms(10, seconds(10, 65, 50) + seconds(3, 65, null) + seconds(10, 65, 50)))
        assertEquals(listOf(5, 18), alarms(10, seconds(10, 65, 50) + seconds(3, 45, null) + seconds(10, 65, 50)))
        assertEquals("another village", listOf(5, 35), alarms(10, seconds(10, 65, 50) + seconds(20, 65, null) + seconds(10, 65, 50)))
    }

    @Test
    fun `is silent when switched off or without a limit`() {
        assertEquals(emptyList<Int>(), alarms(0, seconds(60, 130, 50)))
        assertEquals(emptyList<Int>(), alarms(5, seconds(60, 130, null)))
    }
}
