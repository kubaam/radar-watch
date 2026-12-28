package com.ambry.radarwatch.core

import kotlin.math.PI
import kotlin.math.sin

/** A signal of its own for everything the driver may hear, told apart by melody and rhythm. [notes] are (Hz, ms). */
enum class Tone(private val notes: List<Pair<Int, Int>>) {
    /** Two even beeps. */
    CAMERA(listOf(1_100 to 130, 0 to 80, 1_100 to 130)),

    /** Two beeps, the second higher. */
    VARIABLE(listOf(1_100 to 130, 0 to 80, 1_480 to 130)),

    /** One long and two short, like a light that changes. */
    SIGNAL(listOf(1_000 to 240, 0 to 60, 1_000 to 60, 0 to 60, 1_000 to 60)),

    /** Two quick beeps and a long high one. */
    REPORTED(listOf(1_100 to 80, 0 to 50, 1_100 to 80, 0 to 50, 1_480 to 200)),

    /** Short and long, both low. */
    ZONE(listOf(620 to 140, 0 to 60, 620 to 300)),

    /** Two quick runs up, like a scanner that found something. */
    RADIO(listOf(900 to 60, 1_200 to 60, 1_500 to 60, 0 to 90, 900 to 60, 1_200 to 60, 1_500 to 60)),

    /** Like a siren. */
    PATROL(listOf(880 to 160, 1_320 to 160, 880 to 160, 1_320 to 160)),

    /** Three steps up at the start of a section, three down at its end. */
    SECTION(listOf(660 to 110, 0 to 30, 880 to 110, 0 to 30, 1_175 to 170)),
    SECTION_END(listOf(1_175 to 110, 0 to 30, 880 to 110, 0 to 30, 660 to 170)),

    /** Fast and high. */
    SPEEDING(List(5) { listOf(1_760 to 60, 0 to 50) }.flatten()),

    /** One long and calm. */
    NOTICE(listOf(780 to 320)),

    /** A quick chirp: done. */
    SAVED(listOf(1_320 to 60, 1_980 to 90)),

    /** High, low, high. */
    ACCIDENT(listOf(1_400 to 140, 700 to 140, 1_400 to 140, 700 to 140)),

    /** Two slow low pulses. */
    JAM(listOf(440 to 180, 0 to 120, 440 to 180)),

    /** Like a hammer. */
    WORKS(List(4) { listOf(520 to 50, 0 to 70) }.flatten()),

    /** Three steps down to the bottom. */
    CLOSED(listOf(700 to 140, 0 to 40, 500 to 140, 0 to 40, 350 to 220)),

    /** Down and up again: something is on the road. */
    HAZARD(listOf(988 to 90, 0 to 50, 659 to 130, 0 to 50, 988 to 90)),

    /** Low and falling. */
    PROBLEM(listOf(520 to 200, 0 to 40, 390 to 320)),

    /** Two low beeps and a lower one. */
    DASHCAM(listOf(390 to 130, 0 to 60, 390 to 130, 0 to 60, 300 to 260));

    val durationMs: Int get() = notes.sumOf { it.second }

    /** Mono 16-bit samples. */
    fun pcm(sampleRate: Int): ByteArray {
        val bytes = ByteArray(notes.sumOf { (_, ms) -> sampleRate * ms / 1_000 } * 2)
        var at = 0
        for ((hertz, ms) in notes) {
            val length = sampleRate * ms / 1_000
            for (i in 0 until length) {
                val fade = minOf(i, length - i, FADE) / FADE.toDouble()
                val sample = (sin(2 * PI * hertz * i / sampleRate) * fade * LOUDNESS).toInt()
                bytes[at++] = sample.toByte()
                bytes[at++] = (sample shr 8).toByte()
            }
        }
        return bytes
    }

    companion object {
        /** Samples of a soft start and end; without them every note would click. */
        private const val FADE = 150
        private const val LOUDNESS = 22_000
    }
}
