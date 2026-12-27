package com.ambry.radarwatch.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OncePerDriveTest {
    @Test
    fun `comes once until the car is parked again`() {
        val start = OncePerDrive()
        assertFalse("only woken up", start.onState(driving = true, speedMps = 0.5))
        assertTrue(start.onState(driving = true, speedMps = 8.0))
        assertFalse(start.onState(driving = true, speedMps = 0.0))
        assertFalse("after a red light", start.onState(driving = true, speedMps = 9.0))
        assertFalse(start.onState(driving = false, speedMps = 0.0))
        assertTrue("the next drive", start.onState(driving = true, speedMps = 9.0))
    }
}
