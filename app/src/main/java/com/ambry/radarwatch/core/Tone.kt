package com.ambry.radarwatch.core

import kotlin.math.PI
import kotlin.math.sin

/** A signal of its own for everything the driver may hear, told apart by melody and rhythm. [notes] are (Hz, ms). */
enum class Tone(private val notes: List<Pair<Int, Int>>) {
    /** Two even beeps. */
    CAMERA(listOf(1_100 to 130, 0 to 80, 1_100 to 130)),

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

    /** Down and up again: something is on the road. */
    TRAFFIC(listOf(988 to 90, 0 to 50, 659 to 130, 0 to 50, 988 to 90)),

    /** Low and falling. */
    PROBLEM(listOf(520 to 200, 0 to 40, 390 to 320));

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

        fun of(kind: CameraKind): Tone = when (kind) {
            CameraKind.SPOT, CameraKind.VARIABLE, CameraKind.SIGNAL, CameraKind.REPORTED -> CAMERA
            CameraKind.SECTION -> SECTION
            CameraKind.ZONE -> NOTICE
            CameraKind.PATROL -> PATROL
            CameraKind.ACCIDENT, CameraKind.HAZARD, CameraKind.JAM, CameraKind.WORKS, CameraKind.CLOSED -> TRAFFIC
        }
    }
}
