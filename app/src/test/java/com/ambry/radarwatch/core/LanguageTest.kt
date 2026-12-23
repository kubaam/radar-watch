package com.ambry.radarwatch.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LanguageTest {
    @After
    fun czechAgain() {
        Texts.english = false
    }

    @Test
    fun `the phone decides unless the user does`() {
        assertFalse(Language.AUTO.isEnglish("cs"))
        assertFalse(Language.AUTO.isEnglish("sk"))
        assertTrue(Language.AUTO.isEnglish("en"))
        assertTrue(Language.AUTO.isEnglish("de"))
        assertFalse(Language.CZECH.isEnglish("en"))
        assertTrue(Language.ENGLISH.isEnglish("cs"))
    }

    @Test
    fun `the ride is told in English`() {
        Texts.english = true
        assertEquals("Ride 210.5 km in 2 h 5 min, average 101 km/h, cameras: 3", TripSummary(210_460.0, 7_500_000, 3).text())
    }

    @Test
    fun `no Czech text is left without English`() {
        val czech = Regex(""""[^"]*[ěščřžýáíéúůťďňóĚŠČŘŽÝÁÍÉÚŤĎŇÓ][^"]*"""")
        // These read Czech signs and notifications instead of showing anything.
        val readers = setOf("AppReport.kt", "SignText.kt", "Parsers.kt")
        val left = File("src/main/java").walk().filter { it.extension == "kt" && it.name !in readers }.flatMap { file ->
            // Joins texts that continue on the next line with the tr( they belong to.
            file.readText().replace(Regex("""(tr\(|\+)\s*\n\s*"""), "$1").lines().filter { line ->
                czech.containsMatchIn(line) && "tr(" !in line && "Čeština" !in line && !line.trimStart().startsWith("//")
            }.map { "${file.name}: ${it.trim()}" }
        }.toList()
        assertEquals(emptyList<String>(), left)
    }

    @Test
    fun `every voice prompt exists in both languages`() {
        fun prompts(folder: String) = File("src/main/res/$folder").list().orEmpty().filter { it.endsWith(".pcm") }.toSet()
        assertEquals(prompts("raw"), prompts("raw-en"))
        assertTrue("v_patrol.pcm" in prompts("raw"))
    }
}
