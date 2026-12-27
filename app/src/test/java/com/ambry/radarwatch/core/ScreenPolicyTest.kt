package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenPolicyTest {
    private fun lit(driving: Boolean = true, plugged: Boolean = false, riding: Boolean = true, stood: Long = 0, silent: Long = 0) =
        staysLit(driving, plugged, riding, stood, silent)

    @Test
    fun litOnlyOnChargerOrOnTheRoad() {
        assertEquals("moving on battery", true, lit())
        assertEquals("traffic light on battery", true, lit(stood = 59_999))
        assertEquals("standing on battery", false, lit(stood = 60_000))
        assertEquals("standing on a charger", true, lit(plugged = true, stood = 200_000))
        assertEquals("not set off yet, on battery", false, lit(riding = false))
        assertEquals("not set off yet, on a charger", true, lit(plugged = true, riding = false))
        assertEquals("tunnel on battery", true, lit(stood = 90_000, silent = 90_000))
        assertEquals("parked on a charger", false, lit(driving = false, plugged = true))
    }
}
