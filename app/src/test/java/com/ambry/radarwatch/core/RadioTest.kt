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
}
