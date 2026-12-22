package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DataTest {
    private fun asset(name: String) = File("src/main/assets/$name").readText()

    @Test
    fun `bundled MapAtlas file parses completely`() {
        val cameras = Parsers.mapAtlas(asset("mapatlas_cz.geojson"))
        assertEquals(859, cameras.size)
        assertEquals(859, cameras.distinctBy { it.id }.size)
        assertTrue(cameras.all { it.lat in 48.5..51.1 && it.lon in 12.0..18.9 })
    }

    @Test
    fun `bundled data of the city of Most parses`() {
        val cameras = Parsers.most(asset("most.geojson"))
        assertEquals(21, cameras.size)
        assertTrue(cameras.all { it.lat in 50.4..50.6 && it.lon in 13.5..13.8 })
    }

    @Test
    fun `bundled OpenStreetMap file gives every kind of place`() {
        val cameras = Parsers.overpass(asset("osm_cz.json"))
        val kinds = cameras.groupingBy { it.kind }.eachCount()
        println("OSM: ${cameras.size} $kinds")
        assertEquals(cameras.size, cameras.distinctBy { it.id }.size)
        assertTrue("$kinds", kinds.getValue(CameraKind.ZONE) > 300)
        assertTrue("$kinds", kinds.getValue(CameraKind.SECTION) > 150)
        assertTrue("$kinds", kinds.getValue(CameraKind.SPOT) > 500)
    }

    @Test
    fun `relation direction wins over the node`() {
        val json = """{"elements":[
            {"type":"node","id":1,"lat":50.0,"lon":14.0},
            {"type":"node","id":2,"lat":50.001,"lon":14.0,"tags":{"highway":"speed_camera","direction":"0","maxspeed":"50"}},
            {"type":"node","id":3,"lat":50.1,"lon":14.0,"tags":{"highway":"speed_camera","direction":"SW"}},
            {"type":"relation","id":9,"tags":{"type":"enforcement","enforcement":"maxspeed"},
             "members":[{"type":"node","ref":1,"role":"from"},{"type":"node","ref":2,"role":"device"}]}]}"""
        val (fromRelation, fromNode) = Parsers.overpass(json)
        assertEquals("r9-2", fromRelation.ref)
        assertEquals(0, fromRelation.travelDeg)
        assertEquals(50, fromRelation.limitKph)
        assertFalse(fromRelation.eitherWay)
        assertEquals("n3", fromNode.ref)
        assertEquals(225, fromNode.travelDeg)
        assertTrue(fromNode.eitherWay)
    }

    @Test
    fun `a relation with missing nodes is skipped`() {
        val json = """{"elements":[{"type":"relation","id":9,"tags":{"type":"enforcement","enforcement":"average_speed"},
             "members":[{"type":"node","ref":1,"role":"from"},{"type":"node","ref":2,"role":"to"}]}]}"""
        assertTrue(Parsers.overpass(json).isEmpty())
    }

    @Test
    fun `an Overpass timeout is an error, not an empty list`() {
        assertThrows(IllegalStateException::class.java) {
            Parsers.overpass("""{"elements":[],"remark":"runtime error: Query timed out"}""")
        }
    }

    @Test
    fun `reads enforcement signs despite OCR noise`() {
        for (text in listOf("MĚŘENÍ RYCHLOSTI", "Měření\nrychlosti", "MERENl RYCHLOSTI", "ÚSEKOVÉ MĚŘENÍ", "RADAR", "Meranie rýchlosti")) {
            assertTrue(text, SignText.isEnforcementSign(text))
        }
        for (text in listOf("", "PRAHA 12", "RYCHLOOBČERSTVENÍ", "MĚŘENÍ EMISÍ", "PARDUBICE")) {
            assertFalse(text, SignText.isEnforcementSign(text))
        }
    }

    @Test
    fun `finds makers in monitor mode frames`() {
        val beacon = "20:18:56 6.0 Mb/s 5180 MHz 11a -68dBm signal BSSID:02:11:22:33:44:55 DA:ff:ff:ff:ff:ff:ff SA:02:11:22:33:44:55 Beacon (GATSO-7) [6.0* 9.0 Mbit] ESS"
        val station = "20:18:57 2412 MHz 11g -80dBm signal RA:02:11:22:33:44:55 TA:48:e3:c3:0a:0b:0c Request-To-Send"
        assertEquals("GATSO" to "02:11:22:33:44:55", RadioSignatures.matchFrame(beacon))
        assertEquals("Jenoptik" to "48:e3:c3:0a:0b:0c", RadioSignatures.matchFrame(station))
        assertNull(RadioSignatures.matchFrame(beacon.replace("GATSO-7", "Domov")))
        val filter = Regex(RadioSignatures.framePattern, RegexOption.IGNORE_CASE)
        assertTrue(filter.containsMatchIn(beacon) && filter.containsMatchIn(station))
        assertFalse(filter.containsMatchIn(beacon.replace("GATSO-7", "Domov")))
    }

    @Test
    fun `matches makers by prefix or name`() {
        assertEquals("Jenoptik", RadioSignatures.match("48:e3:c3:01:02:03", null))
        assertEquals("Tattile", RadioSignatures.match("DC:4A:9E:6F:00:00", ""))
        assertNull(RadioSignatures.match("DC:4A:9E:5F:00:00", "Domov"))
        assertEquals("UNICAM", RadioSignatures.match("00:00:00:00:00:00", "UNICAM-17"))
    }
}
