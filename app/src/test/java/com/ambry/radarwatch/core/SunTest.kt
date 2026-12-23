package com.ambry.radarwatch.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SunTest {
    private fun up(time: String, lat: Double = 50.0755, lon: Double = 14.4378) = isSunUp(lat, lon, Instant.parse(time).toEpochMilli())

    @Test
    fun `sunrise and sunset in Prague`() {
        // Summer solstice: 04:51 to 21:16 local time.
        assertFalse(up("2026-06-21T02:41:00Z"))
        assertTrue(up("2026-06-21T03:01:00Z"))
        assertTrue(up("2026-06-21T19:06:00Z"))
        assertFalse(up("2026-06-21T19:26:00Z"))
        // Winter solstice: 07:59 to 16:02 local time.
        assertFalse(up("2026-12-21T06:49:00Z"))
        assertTrue(up("2026-12-21T07:09:00Z"))
        assertTrue(up("2026-12-21T14:52:00Z"))
        assertFalse(up("2026-12-21T15:12:00Z"))
    }

    @Test
    fun `polar day, polar night and the other side of the world`() {
        assertTrue(up("2026-06-21T23:00:00Z", 69.65, 18.96))
        assertFalse(up("2026-12-21T11:00:00Z", 69.65, 18.96))
        assertTrue(up("2026-06-21T00:00:00Z", 0.0, 180.0))
        assertFalse(up("2026-06-21T12:00:00Z", 0.0, 180.0))
    }
}
