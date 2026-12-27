package com.ambry.radarwatch.core

/**
 * Whether the app may hold the screen lit. On a charger the whole ride, on battery only while the car moves: a parked
 * phone would drain itself. When GPS falls silent during a ride (a tunnel), the car is taken as moving.
 */
fun staysLit(driving: Boolean, plugged: Boolean, riding: Boolean, stoodMs: Long, gpsSilentMs: Long): Boolean =
    driving && (plugged || (riding && (stoodMs < DARK_AFTER_MS || gpsSilentMs >= GPS_SILENT_MS)))

private const val DARK_AFTER_MS = 60_000L
private const val GPS_SILENT_MS = 10_000L
