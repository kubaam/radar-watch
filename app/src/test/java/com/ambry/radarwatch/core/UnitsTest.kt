package com.ambry.radarwatch.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class UnitsTest {
    @After
    fun metric() {
        Units.country = ""
    }

    @Test
    fun metricByDefault() {
        assertEquals("km/h", Units.speed)
        assertEquals(50, Units.speed(50))
        assertEquals("350 m", Units.distance(348.0))
        assertEquals("300 m", Units.distance(348.0, step = 100))
    }

    @Test
    fun signsInMilesComeBackUnchanged() {
        Units.country = "GB"
        for (mph in 5..85 step 5) assertEquals(mph, Units.speed((mph * Units.KPH_PER_MPH).toInt()))
        assertEquals("mph", Units.speed)
        assertEquals("300 yd", Units.distance(280.0))
        assertEquals("0.5 mi", Units.distance(800.0))
        assertEquals("1 mi", Units.distance(1_600.0))
        Units.country = "US"
        assertEquals("500 ft", Units.distance(150.0))
    }
}
