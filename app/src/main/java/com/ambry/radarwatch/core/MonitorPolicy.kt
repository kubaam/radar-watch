package com.ambry.radarwatch.core

/**
 * Capturing all Wi-Fi traffic takes the whole chip, so a hotspot in the car goes first. Right after
 * setting off the phone gets a while to find it. [hotspotNear] means that the linked phone, which
 * shares its internet, is in the car.
 */
fun mayCaptureWifi(running: Boolean, onWifi: Boolean, ridingMs: Long, hotspotNear: Boolean): Boolean =
    !hotspotNear && (running || (!onWifi && ridingMs >= HOTSPOT_WAIT_MS))

private const val HOTSPOT_WAIT_MS = 60_000L
