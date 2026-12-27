package com.ambry.radarwatch.core

import kotlin.math.roundToInt

/** The notification about the camera ahead, redrawn as the car nears it. */
data class AlertNote(val title: String, val text: String, val progress: Int, val tooFast: Boolean)

fun alertNote(label: String, camera: SpeedCamera, meters: Double, startMeters: Double, speedKph: Double): AlertNote {
    val tooFast = camera.limitKph != null && speedKph.roundToInt() > camera.limitKph + AlertEngine.TOLERANCE_KPH
    val distance = Units.distance(meters, step = if (meters > 200) 50 else 10)
    val limit = camera.limitKph?.let { "limit ${Units.speed(it)} ${Units.speed}" }
    val speed = if (tooFast) tr("zpomalte, jedete ${Units.speed(speedKph)}", "slow down, you go ${Units.speed(speedKph)}") else null
    return AlertNote(
        title = tr("$label za $distance", "$label in $distance"),
        text = listOfNotNull(limit, speed).joinToString(", "),
        progress = (100 - meters / startMeters.coerceAtLeast(1.0) * 100).roundToInt().coerceIn(0, 100),
        tooFast = tooFast,
    )
}
