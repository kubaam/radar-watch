package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WorldTilesTest {
    private fun names(lat: Double, lon: Double) = tilesAround(lat, lon).map { it.name }.toSet()

    @Test
    fun loadsNeighboursOnlyNearTheEdge() {
        assertEquals(setOf("50_10"), names(52.5, 12.5))
        assertEquals("Prague lies near two edges", setOf("50_10", "50_15", "45_10", "45_15"), names(50.08, 14.42))
        assertEquals(setOf("-35_150"), names(-32.5, 152.5))
    }

    @Test
    fun tellsTheTileUnderTheCar() {
        assertEquals("45_15", tileAt(49.2, 16.6).name)
        assertEquals("the Croatian coast has a tile of its own", "40_15", tileAt(43.5, 16.4).name)
    }

    @Test
    fun crossesTheDateLine() {
        assertEquals(setOf("-20_175", "-20_-180"), names(-17.5, 179.9))
        assertEquals(setOf("85_10"), names(89.9, 12.5))
    }
}
