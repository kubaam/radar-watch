package com.ambry.radarwatch.core

/** Something to do when the car sets off, not again after every red light. */
class OncePerDrive {
    private var done = false

    fun onState(driving: Boolean, speedMps: Double): Boolean {
        if (!driving) done = false
        if (!driving || done || speedMps < SETTING_OFF_MPS) return false
        done = true
        return true
    }

    private companion object {
        const val SETTING_OFF_MPS = 5.0
    }
}
