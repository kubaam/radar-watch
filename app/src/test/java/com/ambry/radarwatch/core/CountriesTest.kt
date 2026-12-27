package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CountriesTest {
    private val countries = File("src/main/assets/countries.txt").useLines { Countries(it) }

    @Test
    fun findsTheCountryOfAPosition() {
        val places = mapOf(
            "CZ" to (50.08 to 14.42), "DE" to (52.52 to 13.40), "SK" to (48.15 to 17.11), "FR" to (48.86 to 2.35), "GB" to (51.51 to -0.13),
            "US" to (39.74 to -104.99), "BR" to (-23.55 to -46.63), "AU" to (-33.87 to 151.0), "ZA" to (-26.20 to 28.05), "JP" to (35.68 to 139.5),
            "LS" to (-29.6 to 28.2), "NO" to (59.91 to 10.75),
        )
        for ((code, place) in places) assertEquals(code, countries.at(place.first, place.second))
        assertNull("Atlantic", countries.at(35.0, -40.0))
    }

    @Test
    fun theNetworkDecidesOnlyNearTheBorder() {
        assertEquals("a stale network", "GB", countries.at(52.49, -1.90, "CZ"))
        assertEquals("Mikulov side of the border", "AT", countries.at(48.80, 16.63, "AT"))
        assertEquals("no SIM card", "CZ", countries.at(50.08, 14.42, null))
        assertEquals("on a bridge", "DK", countries.at(35.0, -40.0, "DK"))
    }

    @Test
    fun warnsAboutTheLaw() {
        assertNotNull(legalWarning("CH"))
        assertNotNull(legalWarning("CY"))
        assertNull(legalWarning("CZ"))
    }
}
