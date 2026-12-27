package com.ambry.radarwatch.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertNoteTest {
    private val camera = SpeedCamera("osm", "1", CameraKind.SPOT, 50.0, 14.0, limitKph = 50)

    @After
    fun metric() {
        Units.country = ""
    }

    @Test
    fun countsDownToTheCamera() {
        val far = alertNote("Radar", camera, 500.0, 500.0, 50.0)
        assertTrue(far.title, "500 m" in far.title)
        assertEquals("limit 50 km/h", far.text)
        assertEquals(0, far.progress)
        assertEquals(75, alertNote("Radar", camera, 125.0, 500.0, 50.0).progress)
        assertEquals("a warning that came late", 100, alertNote("Radar", camera, 0.0, 0.0, 50.0).progress)
    }

    @Test
    fun saysWhenTheCarIsTooFast() {
        assertFalse(alertNote("Radar", camera, 300.0, 500.0, 50.0).tooFast)
        val note = alertNote("Radar", camera, 300.0, 500.0, 71.0)
        assertTrue(note.tooFast)
        assertTrue(note.text, "71" in note.text)
        assertFalse("an unknown limit", alertNote("Radar", camera.copy(limitKph = null), 300.0, 500.0, 200.0).tooFast)
    }

    @Test
    fun usesTheUnitsOfTheCountry() {
        Units.country = "GB"
        assertEquals("limit 31 mph", alertNote("Radar", camera, 300.0, 500.0, 40.0).text)
    }
}
