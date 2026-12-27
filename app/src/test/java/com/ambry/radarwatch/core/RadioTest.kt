package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioTest {
    private val tracker = RadioTracker()

    @Test
    fun `one weak sighting is not enough`() {
        assertNull(tracker.onSighting("a", -88, 0))
        assertNull("the same scan again", tracker.onSighting("a", -88, 200))
        assertEquals(RadioNews.FOUND, tracker.onSighting("a", -85, 5_000))
        assertNull(tracker.onSighting("a", -80, 10_000))
    }

    @Test
    fun `a strong signal is told at once and only once`() {
        assertEquals(RadioNews.CLOSE, tracker.onSighting("a", -60, 0))
        assertNull(tracker.onSighting("a", -55, 5_000))
        assertNull("driving away", tracker.onSighting("a", -85, 10_000))
    }

    @Test
    fun `nearing is told after finding`() {
        tracker.onSighting("a", null, 0)
        assertEquals(RadioNews.FOUND, tracker.onSighting("a", null, 5_000))
        assertEquals(RadioNews.CLOSE, tracker.onSighting("a", -62, 10_000))
    }

    @Test
    fun `equipment riding along stays silent until it is gone for long`() {
        for (second in 0..600 step 5) {
            val news = tracker.onSighting("a", -80, second * 1_000L)
            if (second > 5) assertNull(news)
        }
        assertNull("a companion coming close", tracker.onSighting("a", -50, 605_000))
        assertEquals("met again later", RadioNews.CLOSE, tracker.onSighting("a", -50, 1_300_000))
    }

    private fun part(type: Int, vararg data: Int) = byteArrayOf((data.size + 1).toByte(), type.toByte()) + data.map { it.toByte() }

    private fun text(value: String) = value.map { it.code }.toIntArray()

    private val anyMac = "7A:12:34:56:78:9A"

    @Test
    fun `an error-free sighting counts at once, however weak`() {
        assertEquals(RadioNews.FOUND, tracker.onSighting("a", -101, 0, checked = true))
        assertNull(tracker.onSighting("a", -99, 5_000, checked = true))
    }

    @Test
    fun `body cameras are known by what they send`() {
        val flags = part(0x01, 0x06)
        val serial = flags + part(0xFF, 0x4D, 0x03, 0x02, *text("X60A1234B"))
        assertEquals(Transmitter("Axon", "X60A1234B"), RadioSignatures.matchBroadcast(anyMac, null, serial))
        assertEquals("Axon", RadioSignatures.matchBroadcast(anyMac, null, flags + part(0x16, 0x6B, 0xFE, 1, 2))?.maker)
        assertEquals("Axon", RadioSignatures.matchBroadcast(anyMac, null, flags + part(0x03, 0x0F, 0x18, 0x81, 0xFC))?.maker)
        assertEquals("Axon", RadioSignatures.matchBroadcast(anyMac, null, part(0x21, *IntArray(16), *text("BWCDEVICE")))?.maker)
        assertEquals("Motorola Solutions", RadioSignatures.matchBroadcast(anyMac, null, part(0xFF, 0xEC, 0x04, 1))?.maker)
        assertFalse(RadioSignatures.isPolice("Motorola Solutions"))
    }

    @Test
    fun `ordinary and broken broadcasts are ignored`() {
        assertNull("Apple", RadioSignatures.matchBroadcast(anyMac, "iPhone", part(0x01, 0x06) + part(0xFF, 0x4C, 0x00, 0x10, 0x05)))
        assertNull("no serial number", RadioSignatures.matchBroadcast(anyMac, null, part(0xFF, 0x4D, 0x03, 0x02, 1, 2, 3)))
        for (broken in listOf(byteArrayOf(), byteArrayOf(5), byteArrayOf(30, 0xFF.toByte(), 1), part(0xFF, 1), part(0x16, 1), ByteArray(62))) {
            assertNull(RadioSignatures.matchBroadcast(anyMac, null, broken))
        }
    }

    @Test
    fun `networks of body cameras are known by name`() {
        assertEquals("Axon", RadioSignatures.match("02:00:00:00:00:00", "AB3-X60A1234"))
        assertEquals("Axon", RadioSignatures.match("02:00:00:00:00:00", "AXON-1234"))
        assertNull(RadioSignatures.match("02:00:00:00:00:00", "LAB3-guest"))
        assertTrue(Regex(RadioSignatures.framePattern, RegexOption.IGNORE_CASE).containsMatchIn("Beacon (AB3-X60A1234) [6.0 Mbit]"))
    }

    @Test
    fun `many addresses of one maker are told once a minute`() {
        assertEquals(RadioNews.FOUND, tracker.onSighting("a", -90, 0, checked = true, maker = "Axon"))
        for (i in 1..50) assertNull(tracker.onSighting("fake$i", -90, i * 1_000L, checked = true, maker = "Axon"))
        assertEquals("coming close is news", RadioNews.CLOSE, tracker.onSighting("b", -50, 51_000, checked = true, maker = "Axon"))
        assertNull("too soon", tracker.onSighting("e", -90, 51_500, checked = true, maker = "Axon"))
        assertEquals("still in range when the minute is over", RadioNews.FOUND, tracker.onSighting("e", -90, 112_000, checked = true, maker = "Axon"))
        assertEquals("another maker", RadioNews.FOUND, tracker.onSighting("c", -90, 113_000, checked = true, maker = "Vitronic"))
        assertEquals("a minute later", RadioNews.FOUND, tracker.onSighting("d", -90, 173_000, checked = true, maker = "Axon"))
    }

    @Test
    fun `one maker written in more ways is still one`() {
        assertEquals(RadioNews.FOUND, tracker.onSighting("a", -90, 0, checked = true, maker = "RAMER 10"))
        assertNull(tracker.onSighting("b", -90, 5_000, checked = true, maker = "ramer7"))
    }

    @Test
    fun `makers are found by address and by name`() {
        assertEquals("Axon", RadioSignatures.match("00:25:df:12:34:56", null))
        assertEquals("Simicon", RadioSignatures.match("50:FF:99:0A:BC:DE", null))
        assertNull(RadioSignatures.match("50:FF:99:1A:BC:DE", null))
        assertEquals("TruCAM", RadioSignatures.match("02:00:00:00:00:00", "TruCAM 1234"))
        assertNull(RadioSignatures.match("02:00:00:00:00:00", "Home Wi-Fi"))
        assertTrue(RadioSignatures.isPolice("Zepcam"))
        assertFalse(RadioSignatures.isPolice("Simicon"))
    }

    @Test
    fun `strength is read from a captured frame`() {
        val frame = "12:00:00.1 2412 MHz 11g -71dBm signal antenna 0 BSSID:48:e3:c3:01:02:03 SA:48:e3:c3:01:02:03 Beacon (cam)"
        assertEquals("Jenoptik" to "48:e3:c3:01:02:03", RadioSignatures.matchFrame(frame))
        assertEquals(-71, RadioSignatures.frameStrength(frame))
        assertNull(RadioSignatures.frameStrength("no radio header"))
    }

    @Test
    fun `a quick sweep is read network by network`() {
        val reader = SweepReader()
        val lines = """
            BSS 48:e3:c3:01:02:03(on wlan0)
            	signal: -87.00 dBm
            	SSID: 
            BSS 00:11:22:33:44:55(on wlan0) -- associated
            	signal: -44.00 dBm
            	SSID: AXON-X1 car
            	SSID: a copy from another element
        """.trimIndent().lines()
        assertEquals(listOf(Network("48:e3:c3:01:02:03", "", -87), Network("00:11:22:33:44:55", "AXON-X1 car", -44)), lines.mapNotNull(reader::onLine))
    }
}
