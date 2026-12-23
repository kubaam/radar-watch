package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToneTest {
    @Test
    fun `every signal is short, audible and different`() {
        val sounds = Tone.entries.associateWith { it.pcm(22_050) }
        assertEquals(sounds.size, sounds.values.map { it.toList() }.distinct().size)
        for ((tone, pcm) in sounds) {
            assertTrue("$tone lasts ${tone.durationMs} ms", tone.durationMs in 100..700)
            assertEquals(tone.durationMs * 22_050 * 2 / 1_000.0, pcm.size.toDouble(), 40.0)
            val loudest = pcm.toList().chunked(2).maxOf { (low, high) -> kotlin.math.abs((high.toInt() shl 8) or (low.toInt() and 255)) }
            assertTrue("$tone peaks at $loudest", loudest in 15_000..23_000)
        }
    }

    @Test
    fun `a patrol never sounds like a camera`() {
        assertEquals(Tone.PATROL, Tone.of(CameraKind.PATROL))
        assertTrue(CameraKind.entries.filter { it != CameraKind.PATROL }.none { Tone.of(it) == Tone.PATROL })
    }
}
