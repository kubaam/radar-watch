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

/** The card that pops up in the app with a warning and says what it is about. */
data class Banner(
    val slot: Slot,
    val title: String,
    val text: String = "",
    /** Picture on the card, null for trouble with the phone itself. */
    val kind: CameraKind? = null,
    val limitKph: Int? = null,
    /** Percent of the way to the camera, null when there is nothing to count down to. */
    val progress: Int? = null,
    val urgent: Boolean = false,
) {
    /** Every kind of news has its own place, so that a new one does not wipe out the camera ahead. Drawn in this order. */
    enum class Slot { CAMERA, SPEEDING, SECTION, RADIO, REPORT, SIGN, GPS, PROBLEM }
}

fun cameraBanner(label: String, ahead: CameraAhead, speedKph: Double): Banner {
    // The same scale and rounding as on the sign, which is on the screen too.
    val note = alertNote(label, ahead.camera, ahead.distance, AlertEngine.AHEAD_METERS, speedKph)
    val distance = Units.distance(ahead.distance).replace(' ', '\u00A0') // The unit must not fall to the next line.
    val slowDown = if (note.tooFast) tr("Zpomalte, jedete ${Units.speed(speedKph)}", "Slow down, you go ${Units.speed(speedKph)}") else ""
    return Banner(
        Banner.Slot.CAMERA, tr("$label za $distance", "$label in $distance"), listOf(slowDown, ahead.detail()).filter { it.isNotEmpty() }.joinToString(", "),
        ahead.camera.kind, ahead.camera.limitKph, note.progress, note.tooFast,
    )
}

/** Side of the road and measured traffic, as far as the data know. */
fun CameraAhead.detail(): String = listOfNotNull(
    when (side) {
        Side.LEFT -> tr("vlevo", "left")
        Side.RIGHT -> tr("vpravo", "right")
        null -> null
    },
    if (camera.kind.isTraffic) null else when (measured) {
        Measured.THIS_WAY -> tr("měří váš směr", "measures your way")
        Measured.BOTH_WAYS -> tr("měří oba směry", "measures both ways")
        // Better than to look sure: it may be there for the opposite traffic.
        Measured.UNKNOWN -> if (camera.kind == CameraKind.PATROL) null else tr("možná oba směry", "maybe both ways")
    },
).joinToString(", ")
