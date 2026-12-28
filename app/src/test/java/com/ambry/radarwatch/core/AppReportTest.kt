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
    fun `the length of a section is not a distance to it`() {
        assertEquals("Average speed zone in 310 m", screenReport(listOf("Average speed zone in 310 m")))
        assertNull(screenReport(listOf("Average speed zone next 700\u00A0m")))
        assertNull(screenReport(listOf("Úsekové měření dalších 700 m")))
        assertEquals("Police in 300 m", screenReport(listOf("Average speed zone next 700 m", "Police in 300 m")))
    }

    @Test
    fun `an average speed on the panel of a trip is not a section`() {
        for (label in listOf("Average speed", "Velocidad media", "Vitesse moyenne", "Velocità media", "Prędkość średnia")) {
            assertNull(label, screenReport(listOf(label, "1.2 km")))
            assertFalse(isEnforcementReport("$label 54 km/h"))
        }
    }

    @Test
    fun `Waze is understood in the languages around`() {
        for (patrol in listOf("Policie po 300 m", "Skrytá hlídka po 300 m", "Hliadka o 300 m", "Kontrolle in 300 m", "Police (hidden) in 300 m", "Politi om 300 m", "Poliisi 300 m", "Poliție în 300 m", "Αστυνομία σε 300 m")) {
            assertEquals(patrol, screenReport(listOf(patrol)))
            assertEquals(patrol, CameraKind.PATROL, reportedKind(patrol))
        }
        assertEquals(CameraKind.SECTION, reportedKind("Úsekové měření po 300 m"))
        assertEquals(CameraKind.REPORTED, reportedKind("Pevný radar po 300 m"))
        assertEquals(CameraKind.REPORTED, lastingCamera("Geschwindigkeitsblitzer in 300 m"))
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
    fun `another report after a silence needs to be only a little further`() {
        val filter = ReportFilter()
        assertTrue(filter.isNew("Waze", "Policie, 600 m", 0))
        assertTrue("the first one was gone", filter.isNew("Waze", "Policie, 700 m", 40_000))
        assertFalse("standing", filter.isNew("Waze", "Policie, 710 m", 80_000))
    }

    @Test
    fun `a repeat that has come close may be placed better`() {
        val filter = ReportFilter()
        val news = listOf("2,1 km", "1,9 km", "900 m", "290 m", "100 m").mapIndexed { i, distance -> filter.isNew("Waze", "Radar, $distance", i * 10_000L) to filter.closer }
        assertEquals(listOf(true to false, false to true, false to false, false to true, false to false), news)
        assertTrue(filter.isNew("Waze", "Radar, 800 m", 60_000))
        assertFalse(filter.closer)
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

    @Test
    fun `reports are understood abroad`() {
        for (text in listOf("Polizei in 400 m", "Policja za 400 m", "Policía a 400 m", "Полиция 400 м", "Polis 400 m", "Rendőrség 400 m")) {
            assertTrue(text, isEnforcementReport(text) && isPolice(text))
            assertEquals(text, 400.0, reportMeters(text)!!, 0.1)
        }
        for (text in listOf("Blitzer 300 m", "Fotoradar 300 m", "Autovelox 300 m", "Flitser 300 m")) {
            assertTrue(text, isEnforcementReport(text))
            assertFalse(text, isPolice(text))
        }
        for (text in listOf("Policy update", "Metropolis 400 m", "Tutorial")) assertFalse(text, isEnforcementReport(text))
    }

    @Test
    fun `distances come in miles and feet too`() {
        assertEquals(804.7, reportMeters("Police reported 0.5 mi ahead")!!, 0.1)
        assertEquals(152.4, reportMeters("Speed camera in 500 ft")!!, 0.1)
        assertEquals(1_609.3, reportMeters("Police, 1 mile")!!, 0.1)
        assertNull("minutes are not a distance", reportMeters("Police 5 min"))
    }

    @Test
    fun `only what stands there for good is remembered`() {
        assertEquals(CameraKind.REPORTED, lastingCamera("Radar, 300 m"))
        assertEquals(CameraKind.REPORTED, lastingCamera("Speed camera ahead, 300 m"))
        assertEquals(CameraKind.SECTION, lastingCamera("Úsekové měření, 300 m"))
        assertEquals(CameraKind.SECTION, lastingCamera("Average speed camera, 300 m"))
        for (passing in listOf("Policie, 300 m", "Mobilní radar, 300 m", "Speed trap, 300 m", "Měření rychlosti, 300 m", "Hlídka s radarem, 300 m", "Radar móvil 500 m", "Radar móvel 500 m", "Мобильная камера скорости 300 м")) assertEquals(passing, null, lastingCamera(passing))
        assertTrue(isEnforcementReport("Úsekové měření, 300 m"))
    }
}
