package com.ambry.radarwatch.core

/**
 * Capturing all Wi-Fi traffic takes the whole chip, so a hotspot in the car goes first. Right after
 * setting off the phone gets a while to find it.
 */
fun mayCaptureWifi(running: Boolean, onWifi: Boolean, ridingMs: Long): Boolean =
    running || (!onWifi && ridingMs >= HOTSPOT_WAIT_MS)

private const val HOTSPOT_WAIT_MS = 60_000L
