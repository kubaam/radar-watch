package com.ambry.radarwatch.core

import kotlin.math.PI
import kotlin.math.sin

data class CameraAhead(
    val camera: SpeedCamera,
    val distance: Double,
    /** Where it stands as seen by the driver, null when that is not known. */
    val side: Side? = null,
    val measured: Measured = Measured.UNKNOWN,
    /** Some source knows an ordinary camera here, whatever else stands beside it. */
    val alsoSpot: Boolean = false,
)

/**
 * What the sign shows. Trouble in traffic gives way to a camera or a patrol behind it as soon as that one is close enough
 * to be warned about.
 */
fun List<CameraAhead>.mostImportant(speedMps: Double): CameraAhead? =
    find { !it.camera.kind.isTraffic && it.distance <= AlertEngine.leadMeters(speedMps) } ?: firstOrNull()

/** Limit of the first camera, once it is close enough to be warned about; from further away the road has its own. */
fun List<CameraAhead>.nearLimitKph(speedMps: Double, warnMeters: Int): Int? =
    find { !it.camera.kind.isTraffic && it.distance <= maxOf(AlertEngine.leadMeters(speedMps), warnMeters.toDouble()) }?.camera?.limitKph

/** Which traffic a camera measures. */
enum class Measured {
    UNKNOWN, THIS_WAY, BOTH_WAYS;

    companion object {
        /** Several records may describe one device, and only some of them know the direction. */
        fun of(camera: SpeedCamera, heading: Double, known: Collection<SpeedCamera>): Measured {
            val sure = known.filter {
                it.travelDeg != null && !it.eitherWay && it.isSameDeviceAs(camera)
            }
            return when {
                sure.none { it.measures(heading) } -> UNKNOWN
                sure.any { it.measures((heading + 180) % 360) && !it.measures(heading) } -> BOTH_WAYS
                else -> THIS_WAY
            }
        }
    }
}

data class CameraAlert(val camera: SpeedCamera, val distance: Double, val stage: Stage, val speeding: Boolean) {
    enum class Stage { FAR, NEAR }
}

/** Decides which cameras lie ahead of the car and when to warn about them. */
class AlertEngine {
    private class Warned(
        val camera: SpeedCamera, val heading: Double, var stage: CameraAlert.Stage, var lastSeenMs: Long,
        /** It came close at a legal speed, so the warning to slow down is still to come if the driver speeds up. */
        var legal: Boolean = false,
    )

    private val warned = mutableListOf<Warned>()

    /** Distance of the first warning; 0 leaves it to the speed. */
    var warnMeters = 0

    /** Every device once. With [roads] only those that the road under the car leads to, and with their side. */
    fun ahead(fix: Fix, cameras: Collection<SpeedCamera>, roads: RoadAhead? = null): List<CameraAhead> {
        val heading = fix.bearing ?: return emptyList()
        val ahead = cameras.mapNotNull { camera ->
            val distance = distanceMeters(fix.lat, fix.lon, camera.lat, camera.lon)
            if (distance > AHEAD_METERS || !isAhead(fix, heading, camera, distance)) null
            else CameraAhead(camera, distance, measured = Measured.of(camera, heading, cameras))
        }.sortedBy { it.distance }
        val reached = roads?.reach(fix, ahead.map { it.camera }) ?: return joined(ahead)
        return joined(ahead.filter { it.camera in reached || isInFront(fix, heading, it) }.map { it.copy(side = reached[it.camera]?.side) })
    }

    /**
     * At most one alert per fix: the closest camera that has something new to say.
     * [covered] silences the gantries of a section the driver has already been told about.
     */
    fun onFix(fix: Fix, ahead: List<CameraAhead>, covered: (SpeedCamera) -> Boolean = { false }): CameraAlert? {
        warned.removeAll {
            fix.timeMs - it.lastSeenMs > FORGET_MS ||
                distanceMeters(fix.lat, fix.lon, it.camera.lat, it.camera.lon) > FORGET_METERS ||
                // Passed or turned off before it: the next approach is a new one.
                (it.stage == CameraAlert.Stage.NEAR && fix.timeMs - it.lastSeenMs > LEFT_MS &&
                    distanceMeters(fix.lat, fix.lon, it.camera.lat, it.camera.lon) > LEFT_METERS)
        }
        if (fix.speedKph < MIN_SPEED_KPH) return null
        val heading = fix.bearing ?: return null
        val near = nearMeters(fix.speedMps)
        val lead = lead(fix)
        for (next in ahead) {
            val (camera, distance) = next
            if (distance > lead) break
            if (covered(camera) && !next.alsoSpot) continue
            val speeding = camera.limitKph != null && fix.speedKph > camera.limitKph + TOLERANCE_KPH
            val stage = if (distance <= near) CameraAlert.Stage.NEAR else CameraAlert.Stage.FAR
            // The same device often comes from two databases a few metres apart: treat it as one.
            // Coming back from the other side is a new approach, though, and neither road works nor a patrol, which
            // may be long gone, must silence a camera standing there. Nor does a camera say that a patrol is there too.
            val previous = warned.find {
                it.camera.kind.isTraffic == camera.kind.isTraffic && (it.camera.kind == CameraKind.PATROL) == (camera.kind == CameraKind.PATROL) && angleBetween(it.heading, heading) < 120 && distanceMeters(it.camera.lat, it.camera.lon, camera.lat, camera.lon) < SAME_PLACE_METERS
            }
            if (previous == null) {
                warned += Warned(camera, heading, stage, fix.timeMs, legal = stage == CameraAlert.Stage.NEAR && camera.limitKph != null && !speeding)
                return CameraAlert(camera, distance, stage, speeding)
            }
            previous.lastSeenMs = fix.timeMs
            if (stage == CameraAlert.Stage.NEAR && previous.stage == CameraAlert.Stage.FAR) {
                previous.stage = stage
                if (speeding || camera.limitKph == null) return CameraAlert(camera, distance, stage, speeding)
                previous.legal = true
            }
            if (previous.legal && speeding) {
                previous.legal = false
                return CameraAlert(camera, distance, stage, speeding)
            }
        }
        return null
    }

    private fun lead(fix: Fix) =
        if (warnMeters > 0) maxOf(warnMeters.toDouble(), nearMeters(fix.speedMps)) else leadMeters(fix.speedMps)

    /** The driver has just heard about [camera] in another way, so it is announced again only from close by. */
    fun alreadyTold(fix: Fix, camera: SpeedCamera) {
        val distance = distanceMeters(fix.lat, fix.lon, camera.lat, camera.lon)
        if (distance > lead(fix)) return
        val stage = if (distance <= nearMeters(fix.speedMps)) CameraAlert.Stage.NEAR else CameraAlert.Stage.FAR
        warned += Warned(camera, fix.bearing ?: return, stage, fix.timeMs)
    }

    /** Right in front of the car nothing is left to the map, which has mistakes: a missed camera is worse than a needless warning. */
    private fun isInFront(fix: Fix, heading: Double, next: CameraAhead): Boolean {
        val offAxis = angleBetween(heading, bearingDegrees(fix.lat, fix.lon, next.camera.lat, next.camera.lon))
        return next.distance < AROUND_METERS || (next.distance <= nearMeters(fix.speedMps) && next.distance * sin(offAxis * PI / 180) < FRONT_METERS)
    }

    private fun isAhead(fix: Fix, heading: Double, camera: SpeedCamera, distance: Double): Boolean {
        val offAxis = angleBetween(heading, bearingDegrees(fix.lat, fix.lon, camera.lat, camera.lon))
        if (offAxis >= 90) return false
        val sideways = distance * sin(offAxis * PI / 180)
        val near = distance <= nearMeters(fix.speedMps)
        // Close to the camera only the clearly opposite direction is ruled out: some axes in the databases
        // are plain wrong, and the car may be just turning into the measured road.
        // Traffic was met by somebody who really went that way.
        if (!camera.measures(heading)) return !camera.kind.isTraffic && near && sideways < ROAD_METERS && camera.measures(heading, 125.0)
        if (fix.estimated && offAxis <= ESTIMATED_CONE_DEGREES) return true
        // Roads bend, so accept a wide cone far away, a corridor closer by and any bend just before the camera.
        return offAxis <= CONE_DEGREES || sideways < CORRIDOR_METERS || near
    }

    companion object {
        const val AHEAD_METERS = 2_000.0
        const val TOLERANCE_KPH = 3

        /** Only distances the voice can say. */
        val WARN_METERS = listOf(0, 300, 500, 700, 1_000)
        private const val MIN_SPEED_KPH = 15.0
        private const val CONE_DEGREES = 25.0
        private const val ESTIMATED_CONE_DEGREES = 75.0
        private const val CORRIDOR_METERS = 40.0
        private const val ROAD_METERS = 25.0
        private const val FRONT_METERS = 30.0
        private const val AROUND_METERS = 70.0
        private const val SAME_PLACE_METERS = 120.0
        private const val FORGET_METERS = 2_500.0
        private const val FORGET_MS = 10 * 60_000L

        /** More than [nearMeters] ever is, so a queue in front of the camera does not count as leaving. */
        private const val LEFT_METERS = 500.0
        private const val LEFT_MS = 60_000L

        /** 25 seconds of travel: 350 m at 50 km/h, 900 m at 130 km/h. */
        fun leadMeters(speedMps: Double): Double = (speedMps * 25).coerceIn(300.0, 1_100.0)

        fun nearMeters(speedMps: Double): Double = (speedMps * 9).coerceIn(100.0, 350.0)
    }
}
