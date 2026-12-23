package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppReportTest {
    @Test
    fun `a warning on the screen has a distance next to it`() {
        assertEquals("Policie, 400 m", screenReport(listOf("Plzeňská", "Policie", "400 m", "50")))
        assertEquals("Policie, za 1,2 km", screenReport(listOf("za 1,2 km", "Policie")))
        assertEquals("Police reported 300 m ahead", screenReport(listOf("Police reported 300 m ahead")))
    }

    @Test
    fun `menus and ordinary directions are not warnings`() {
        assertNull(screenReport(emptyList()))
        assertNull(screenReport(listOf("Co vidíte?", "Zácpa", "Policie", "Nehoda", "Nebezpečí")))
        assertNull(screenReport(listOf("400 m", "Odbočte vpravo", "Plzeňská")))
        assertNull("a speed is not a distance", screenReport(listOf("Policie", "50 km/h")))
        assertNull(screenReport(listOf("Radar 50 km/h")))
        assertNull("no wall of text", screenReport(listOf("Policie ".repeat(20), "400 m")))
    }

    @Test
    fun `every report is told once`() {
        val filter = ReportFilter()
        assertTrue(filter.isNew("Waze", "Policie, 1,2 km", 0))
        assertFalse(filter.isNew("Waze", "Policie, 900 m", 10_000))
        assertFalse(filter.isNew("Waze", "Policie, 50 m", 40_000))
        assertTrue("the next patrol", filter.isNew("Waze", "Policie, 800 m", 50_000))
        assertTrue("another app", filter.isNew("Sygic", "Policie, 800 m", 50_000))
        assertFalse("still visible in a traffic jam", filter.isNew("Waze", "Policie, 790 m", 169_000))
        assertTrue(filter.isNew("Waze", "Policie, 790 m", 289_000))
    }

    @Test
    fun `reports without a distance differ by their text`() {
        val filter = ReportFilter()
        assertTrue(filter.isNew("Waze", "Policie, Plzeňská", 0))
        assertFalse(filter.isNew("Waze", "Policie, Plzeňská", 1_000))
        assertTrue(filter.isNew("Waze", "Policie, Husova", 2_000))
    }

    @Test
    fun `a reported camera is not a patrol`() {
        for (text in listOf("Policie, 400 m", "Police reported ahead", "Policejní hlídka", "hlídka")) assertTrue(text, isPolice(text))
        for (text in listOf("Radar 500 m", "Speed camera ahead", "Měření rychlosti")) assertFalse(text, isPolice(text))
    }
}
