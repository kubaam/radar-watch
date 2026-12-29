package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMapTest {
    @Test
    fun `recognises patrol reports and ignores the rest`() {
        for (text in listOf("Policie před vámi", "Nahlášena hlídka, 500 m", "Police reported ahead", "Skrytý radar", "Speed camera ahead")) {
            assertTrue(text, isEnforcementReport(text))
        }
        for (text in listOf("Radarbot is running", "Privacy policy update", "Kolona 5 min", "")) {
            assertFalse(text, isEnforcementReport(text))
        }
    }

    @Test
    fun `hotspot goes before capturing Wi-Fi`() {
        assertFalse(mayCaptureWifi(running = false, onWifi = true, ridingMs = 600_000, hotspotNear = false))
        assertFalse(mayCaptureWifi(running = false, onWifi = false, ridingMs = 5_000, hotspotNear = false))
        assertTrue(mayCaptureWifi(running = false, onWifi = false, ridingMs = 60_000, hotspotNear = false))
        assertTrue(mayCaptureWifi(running = true, onWifi = false, ridingMs = 0, hotspotNear = false))
        assertFalse(mayCaptureWifi(running = true, onWifi = false, ridingMs = 600_000, hotspotNear = true))
        // Linked over the hotspot: capturing would cut that link off, so it gets longer to appear.
        assertFalse(mayCaptureWifi(running = false, onWifi = false, ridingMs = 299_000, hotspotNear = false, linkedOverWifi = true))
        assertTrue(mayCaptureWifi(running = false, onWifi = false, ridingMs = 300_000, hotspotNear = false, linkedOverWifi = true))
        // A capturing phone cannot notice the hotspot, so with a linked phone it has to let go now and then.
        assertTrue(mayCaptureWifi(running = true, onWifi = false, ridingMs = 0, hotspotNear = false, linkedOverWifi = true, capturedMs = 119_000))
        assertFalse(mayCaptureWifi(running = true, onWifi = false, ridingMs = 0, hotspotNear = false, linkedOverWifi = true, capturedMs = 120_000))
        assertTrue(mayCaptureWifi(running = true, onWifi = false, ridingMs = 0, hotspotNear = false, capturedMs = 3_600_000))
    }

    @Test
    fun `tile under the car matches the OpenStreetMap numbering`() {
        // Prague at zoom 15: 2.5 px per tile pixel, computed with the formula from the OSM wiki.
        val view = MapView(50.0875, 14.4213, 0.0, pxPerMeter = 256 * 2.5 / (40_075_016.686 * 0.64159 / 32_768), density = 2.5)
        val under = view.tiles(1.0, 1.0, 1.0).single { it.left <= 0 && it.top <= 0 && it.left + view.tilePx > 0 && it.top + view.tilePx > 0 }
        assertEquals(Tile(15, 17_696, 11_100), under.tile)
        assertEquals(640.0, view.tilePx, 1.0)
    }

    @Test
    fun `tiles cover every corner of a turned view`() {
        for (heading in 0..350 step 10) {
            val view = MapView(50.0, 14.5, heading.toDouble(), pxPerMeter = 0.5, density = 2.75)
            val tiles = view.tiles(aheadPx = 1_000.0, behindPx = 80.0, sidePx = 500.0)
            for ((ahead, side) in listOf(1_000.0 to 500.0, 1_000.0 to -500.0, -80.0 to 500.0, -80.0 to -500.0, 0.0 to 0.0)) {
                val angle = Math.toRadians(heading.toDouble())
                val east = ahead * Math.sin(angle) + side * Math.cos(angle)
                val south = -(ahead * Math.cos(angle) - side * Math.sin(angle))
                assertTrue(
                    "heading $heading, corner $ahead $side",
                    tiles.any { east in it.left..it.left + view.tilePx && south in it.top..it.top + view.tilePx },
                )
            }
            assertTrue("${tiles.size} tiles", tiles.size < 30)
        }
    }
}
