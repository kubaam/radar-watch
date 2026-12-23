package com.ambry.radarwatch.core

/**
 * Capturing all Wi-Fi traffic takes the whole chip, so a hotspot in the car goes first. Right after
 * setting off the phone gets a while to find it. [hotspotNear] means that the linked phone, which
 * shares its internet, is in the car. With [linkedOverWifi] the wait is longer, because capturing would cut the link off
 * until the next parking.
 */
fun mayCaptureWifi(running: Boolean, onWifi: Boolean, ridingMs: Long, hotspotNear: Boolean, linkedOverWifi: Boolean = false): Boolean =
    !hotspotNear && (running || (!onWifi && ridingMs >= if (linkedOverWifi) LINK_WAIT_MS else HOTSPOT_WAIT_MS))

private const val HOTSPOT_WAIT_MS = 60_000L
private const val LINK_WAIT_MS = 5 * 60_000L
