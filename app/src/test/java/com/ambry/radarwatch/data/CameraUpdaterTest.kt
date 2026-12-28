package com.ambry.radarwatch.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraUpdaterTest {
    private val prague = 50.08 to 14.42
    private val updates = mapOf("osm:CZ" to 0L, "osm:tile:50_10" to 200L, "osm:tile:45_10" to 300L, "mapatlas:CZ" to 100L, "most" to 900L)

    @Test
    fun `one source that answers does not hide those that fail`() {
        assertEquals(100L, CameraUpdater.lastCheckMs(updates, "CZ", prague))
        assertEquals(200L, CameraUpdater.lastCheckMs(updates + ("mapatlas:CZ" to 800L), "CZ", prague))
        assertEquals("parked", 300L, CameraUpdater.lastCheckMs(updates + ("mapatlas:CZ" to 800L), "CZ", null))
    }

    @Test
    fun `cameras from the installation were never checked`() {
        assertEquals(0L, CameraUpdater.lastCheckMs(emptyMap(), "CZ", null))
        assertEquals("only Most has answered", 0L, CameraUpdater.lastCheckMs(mapOf("osm:CZ" to 0L, "mapatlas:CZ" to 0L, "most" to 900L), "CZ", prague))
        assertEquals("a tile that is not here yet", 0L, CameraUpdater.lastCheckMs(updates, "CZ", 60.0 to 14.0))
    }

    @Test
    fun `a country without MapAtlas has only its tile`() {
        assertEquals(200L, CameraUpdater.lastCheckMs(updates, "XX", prague))
    }
}
