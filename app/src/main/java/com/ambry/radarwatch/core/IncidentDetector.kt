package com.ambry.radarwatch.core

/** Recognises a crash from the accelerometer and emergency braking from GPS speed. */
class IncidentDetector {
    private var hardSamples = 0
    private var lastMps: Double? = null
    private var lastSpeedMs = 0L

    /** [mps2] is acceleration without gravity. One hard sample is a pothole, two in a row an impact. */
    fun onAcceleration(mps2: Double): Boolean {
        hardSamples = if (mps2 >= IMPACT_MPS2) hardSamples + 1 else 0
        return hardSamples == IMPACT_SAMPLES
    }

    fun onSpeed(mps: Double, timeMs: Long): Boolean {
        val before = lastMps
        val seconds = (timeMs - lastSpeedMs) / 1000.0
        lastMps = mps
        lastSpeedMs = timeMs
        if (before == null || before < BRAKING_FROM_MPS || seconds !in 0.5..3.0) return false
        return (before - mps) / seconds >= BRAKING_MPS2
    }

    // shortcut: thresholds are not tuned on real crashes, adjust them if rough roads save too many clips
    companion object {
        const val IMPACT_MPS2 = 25.0
        const val IMPACT_SAMPLES = 2
        const val BRAKING_MPS2 = 6.5
        const val BRAKING_FROM_MPS = 8.0
    }
}
