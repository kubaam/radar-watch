package com.ambry.radarwatch.core

private const val SAME_DEVICE_METERS = 60.0

/** Kinds that different sources use for one and the same device. */
private val CameraKind.family: CameraKind
    get() = when (this) {
        CameraKind.SIGNAL, CameraKind.VARIABLE, CameraKind.REPORTED -> CameraKind.SPOT
        else -> this
    }

/** Whether two records, usually from different sources, describe one device. */
fun SpeedCamera.isSameDeviceAs(other: SpeedCamera): Boolean =
    kind.family == other.kind.family && distanceMeters(lat, lon, other.lat, other.lon) < SAME_DEVICE_METERS

/** One record for each device on the map, the most telling one. */
fun oneForEachDevice(cameras: Collection<SpeedCamera>): List<SpeedCamera> {
    val kept = mutableListOf<SpeedCamera>()
    for (camera in cameras.sortedBy { (if (it.limitKph == null) 2 else 0) + if (it.travelDeg == null || it.eitherWay) 1 else 0 }) {
        // Most are far away, and comparing latitudes is much cheaper than a distance.
        if (kept.none { kotlin.math.abs(it.lat - camera.lat) < 0.001 && it.isSameDeviceAs(camera) }) kept += camera
    }
    return kept
}

/** A gantry of a section is often recorded as an ordinary camera too, and the driver needs to hear about the section. */
private fun SpeedCamera.isSameGantryAs(other: SpeedCamera): Boolean =
    setOf(kind, other.kind) == setOf(CameraKind.SECTION, CameraKind.SPOT) && distanceMeters(lat, lon, other.lat, other.lon) < SAME_DEVICE_METERS

/** Joins what several records of one device know. The closest one gives the distance, so [ahead] must be sorted by it. */
internal fun joined(ahead: List<CameraAhead>): List<CameraAhead> {
    val devices = mutableListOf<MutableList<CameraAhead>>()
    for (next in ahead) (devices.find { it.first().camera.run { isSameDeviceAs(next.camera) || isSameGantryAs(next.camera) } } ?: mutableListOf<CameraAhead>().also(devices::add)) += next
    return devices.map { records ->
        val first = records.first()
        first.copy(
            camera = (records.find { it.camera.kind == CameraKind.SECTION } ?: first).camera.copy(
                limitKph = records.firstNotNullOfOrNull { it.camera.limitKph },
                end = records.firstNotNullOfOrNull { it.camera.end },
            ),
            side = records.firstNotNullOfOrNull { it.side },
            measured = records.maxOf { it.measured },
            alsoSpot = records.any { it.camera.kind == CameraKind.SPOT },
        )
    }
}
