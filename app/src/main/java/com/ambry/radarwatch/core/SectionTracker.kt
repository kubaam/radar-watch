package com.ambry.radarwatch.core

sealed interface SectionEvent {
    data object Started : SectionEvent
    data class Ended(val averageKph: Double, val limitKph: Int?) : SectionEvent
    data object AverageTooHigh : SectionEvent
}

/**
 * Measures the average speed inside average-speed sections.
 *
 * OpenStreetMap sections carry their end point. MapAtlas only lists unpaired gantries, so there the
 * next gantry passed closes the section.
 */
class SectionTracker {
    private var open: SpeedCamera? = null
    private var startTime = 0L
    private var travelled = 0.0
    private var lastWarning = 0L
    private var previous: Fix? = null

    private var approaching: SpeedCamera? = null
    private var closest = Double.MAX_VALUE
    private var lastPassed: GeoPoint? = null

    val limitKph: Int? get() = open?.limitKph

    /**
     * Inside a section the average is what counts and it has a warning of its own, but only for the limit of the section:
     * the driver may have turned off it, or the limit of the section may not be known.
     */
    fun watchesLimit(roadLimitKph: Int?): Boolean = open != null && limitKph != null && limitKph == roadLimitKph

    /** True for all gantries along the section being measured. Sections that follow it are not covered. */
    fun covers(camera: SpeedCamera): Boolean {
        val section = open ?: return false
        val end = section.end ?: return false
        if (camera.kind != CameraKind.SECTION) return false
        if (camera.id == section.id) return true
        val detour = distanceMeters(camera.lat, camera.lon, section.lat, section.lon) +
            distanceMeters(camera.lat, camera.lon, end.lat, end.lon) -
            distanceMeters(section.lat, section.lon, end.lat, end.lon)
        return camera.end == null && detour < REARM_METERS
    }
    var averageKph: Double? = null
        private set

    /**
     * Highest speed that still brings the average down to the limit by the end of the section. Null when the
     * average is fine, when the end is not known and when only crawling would help.
     */
    var adviceKph: Int? = null
        private set

    fun onFix(fix: Fix, cameras: Collection<SpeedCamera>): SectionEvent? {
        previous?.let {
            if (fix.timeMs - it.timeMs > MAX_GAP_MS) close()
            else travelled += distanceMeters(it.lat, it.lon, fix.lat, fix.lon)
        }
        previous = fix
        lastPassed?.let { if (distanceMeters(fix.lat, fix.lon, it.lat, it.lon) > REARM_METERS) lastPassed = null }

        val section = open
        val gantries = if (section?.end != null) {
            listOf(section.copy(lat = section.end.lat, lon = section.end.lon, travelDeg = null))
        } else {
            cameras.filter { it.kind == CameraKind.SECTION }
        }
        val passed = detectPass(fix, gantries)

        if (section == null) {
            if (passed == null) return null
            start(passed, fix)
            return SectionEvent.Started
        }

        val seconds = (fix.timeMs - startTime) / 1000.0
        val average = if (seconds >= 5) travelled / seconds * 3.6 else fix.speedKph
        averageKph = average
        adviceKph = advice(section, fix, seconds)
        // Driving much further than the section is long means the driver turned off it.
        val maxLength = section.end?.let { distanceMeters(section.lat, section.lon, it.lat, it.lon) * 1.5 + 500 }
            ?: MAX_UNPAIRED_METERS
        if (travelled > maxLength) {
            close()
            return null
        }
        if (passed != null) {
            if (section.end == null && passed.end != null) {
                // The same start is known precisely from the other database: switch to it silently.
                start(passed, fix)
                return null
            }
            if (travelled >= MIN_SECTION_METERS) {
                close()
                // Sections often follow one another: the gantry that ends one starts the next.
                cameras.firstOrNull { next ->
                    next.kind == CameraKind.SECTION && next.end != null && next.id != section.id &&
                        fix.bearing != null && next.measures(fix.bearing) &&
                        distanceMeters(passed.lat, passed.lon, next.lat, next.lon) < REARM_METERS
                }?.let { start(it, fix) }
                return SectionEvent.Ended(average, section.limitKph)
            }
        }
        if (section.limitKph != null && average > section.limitKph + 1 &&
            fix.timeMs - startTime > FIRST_WARNING_MS && fix.timeMs - lastWarning > REPEAT_WARNING_MS
        ) {
            lastWarning = fix.timeMs
            return SectionEvent.AverageTooHigh
        }
        return null
    }

    private fun advice(section: SpeedCamera, fix: Fix, seconds: Double): Int? {
        val end = section.end ?: return null
        val limitMps = (section.limitKph ?: return null) / 3.6
        // Seconds by which the car is ahead of one driving at the limit.
        val lead = travelled / limitMps - seconds
        if (lead <= 0) return null
        // The straight line is never longer than the road, so a bend can only make the advice slower, not too fast.
        val left = distanceMeters(fix.lat, fix.lon, end.lat, end.lon)
        val speedMps = left / (left / limitMps + lead)
        return if (speedMps < limitMps * MIN_ADVICE_RATIO) null else (speedMps * 3.6).toInt()
    }

    /** A gantry counts as passed when the distance to it starts growing after having been small. */
    private fun detectPass(fix: Fix, gantries: List<SpeedCamera>): SpeedCamera? {
        val heading = fix.bearing ?: return null
        val target = approaching?.takeIf { old -> gantries.any { it.id == old.id && it.lat == old.lat } }
            ?: gantries
                .filter { it.measures(heading) && !justPassed(it) }
                .minByOrNull { distanceMeters(fix.lat, fix.lon, it.lat, it.lon) }
        val distance = target?.let { distanceMeters(fix.lat, fix.lon, it.lat, it.lon) }
        if (target == null || distance == null || (approaching?.id != target.id && distance > PASS_METERS)) {
            approaching = null
            closest = Double.MAX_VALUE
            return null
        }
        if (approaching?.id != target.id || distance < closest) {
            approaching = target
            closest = distance
            return null
        }
        approaching = null
        closest = Double.MAX_VALUE
        lastPassed = GeoPoint(target.lat, target.lon)
        return target
    }

    /** Ignores the other record of a gantry just passed, except when it adds the missing end point. */
    private fun justPassed(camera: SpeedCamera): Boolean {
        val last = lastPassed ?: return false
        val section = open
        if (section != null && (section.end != null || camera.end != null)) return false
        return distanceMeters(last.lat, last.lon, camera.lat, camera.lon) < REARM_METERS
    }

    private fun start(camera: SpeedCamera, fix: Fix) {
        open = camera
        startTime = fix.timeMs
        travelled = 0.0
        lastWarning = 0L
        averageKph = fix.speedKph
        adviceKph = null
    }

    private fun close() {
        open = null
        averageKph = null
        adviceKph = null
        approaching = null
        closest = Double.MAX_VALUE
    }

    private companion object {
        /** Covers one second of travel at 130 km/h plus the width of a motorway. */
        const val PASS_METERS = 60.0
        const val REARM_METERS = 150.0
        const val MIN_SECTION_METERS = 80.0
        const val MAX_UNPAIRED_METERS = 5_000.0
        /** Slower than this would hold up traffic; 78 km/h on a motorway. */
        const val MIN_ADVICE_RATIO = 0.6
        const val MAX_GAP_MS = 60_000L
        const val FIRST_WARNING_MS = 10_000L
        const val REPEAT_WARNING_MS = 30_000L
    }
}
