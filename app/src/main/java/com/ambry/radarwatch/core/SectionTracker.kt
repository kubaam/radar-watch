package com.ambry.radarwatch.core

sealed interface SectionEvent {
    data object Started : SectionEvent
    data object Ended : SectionEvent
}

/**
 * Knows when the car is inside an average-speed section.
 *
 * OpenStreetMap sections carry their end point. MapAtlas only lists unpaired gantries, so there the
 * next gantry passed closes the section.
 */
class SectionTracker {
    private var open: SpeedCamera? = null
    private var travelled = 0.0
    private var previous: Fix? = null

    private var approaching: SpeedCamera? = null
    private var closest = Double.MAX_VALUE
    private var lastPassed: GeoPoint? = null

    val limitKph: Int? get() = open?.limitKph
    val isInside: Boolean get() = open != null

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

    fun onFix(fix: Fix, cameras: Collection<SpeedCamera>): SectionEvent? {
        val gapMs = previous?.let { fix.timeMs - it.timeMs } ?: 0
        previous?.let { travelled += distanceMeters(it.lat, it.lon, fix.lat, fix.lon) }
        // A long tunnel may hide the car, but with a known end nothing is lost.
        if (gapMs > if (open?.end == null) MAX_GAP_MS else MAX_TUNNEL_MS) close()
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
            start(passed)
            return SectionEvent.Started
        }

        // The end was passed without GPS.
        if (section.end != null && gapMs > BLIND_MS &&
            distanceMeters(section.lat, section.lon, fix.lat, fix.lon) > distanceMeters(section.lat, section.lon, section.end.lat, section.end.lon)
        ) {
            close()
            return SectionEvent.Ended
        }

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
                start(passed)
                return null
            }
            if (travelled >= MIN_SECTION_METERS) {
                close()
                // Sections often follow one another: the gantry that ends one starts the next.
                cameras.firstOrNull { next ->
                    next.kind == CameraKind.SECTION && next.end != null && next.id != section.id &&
                        fix.bearing != null && next.measures(fix.bearing) &&
                        distanceMeters(passed.lat, passed.lon, next.lat, next.lon) < REARM_METERS
                }?.let { start(it) }
                return SectionEvent.Ended
            }
        }
        return null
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

    /** The car has parked: the time until the next fix is not a tunnel. */
    fun reset() {
        close()
        previous = null
    }

    private fun start(camera: SpeedCamera) {
        open = camera
        travelled = 0.0
    }

    private fun close() {
        open = null
        approaching = null
        closest = Double.MAX_VALUE
    }

    private companion object {
        /** Covers one second of travel at 130 km/h plus the width of a motorway. */
        const val PASS_METERS = 60.0
        const val REARM_METERS = 150.0
        const val MIN_SECTION_METERS = 80.0
        const val MAX_UNPAIRED_METERS = 5_000.0
        const val MAX_GAP_MS = 60_000L
        const val MAX_TUNNEL_MS = 10 * 60_000L

        /** Longer than the fixes ever are apart with GPS, which sees the car pass the end. */
        const val BLIND_MS = 10_000L
    }
}
