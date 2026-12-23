package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HidePromptTest {
    private val first = SpeedCamera("osm", "1", CameraKind.SPOT, 50.0, 14.0)
    private val second = SpeedCamera("osm", "2", CameraKind.SPOT, 50.01, 14.0)
    private val prompt = HidePrompt()

    @Test
    fun `offered near the camera and a while after it`() {
        assertNull(prompt.onFix(listOf(CameraAhead(first, 301.0)), 0))
        assertEquals(first, prompt.onFix(listOf(CameraAhead(first, 300.0)), 1_000))
        assertEquals(first, prompt.onFix(emptyList(), 21_000))
        assertNull(prompt.onFix(emptyList(), 21_001))
    }

    @Test
    fun `the next camera waits for its turn`() {
        prompt.onFix(listOf(CameraAhead(first, 100.0)), 0)
        assertEquals(first, prompt.onFix(listOf(CameraAhead(second, 200.0)), 10_000))
        assertEquals(second, prompt.onFix(listOf(CameraAhead(second, 50.0)), 20_001))
        prompt.clear()
        assertNull(prompt.onFix(emptyList(), 20_002))
    }
}
