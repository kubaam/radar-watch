package com.ambry.radarwatch.core

/** How loudly the app tells about one kind of news. */
enum class AlertLevel { VOICE, BEEP, CARD, OFF }

/** Everything the app warns about. Each has its own picture, melody and [AlertLevel], in the order of the settings. */
enum class AlertType(val tone: Tone, val kind: CameraKind? = null, private val spoken: Boolean = true) {
    PATROL(Tone.PATROL, CameraKind.PATROL),
    CAMERA(Tone.CAMERA, CameraKind.SPOT),
    SECTION(Tone.SECTION, CameraKind.SECTION),
    REPORTED(Tone.REPORTED, CameraKind.REPORTED),
    VARIABLE(Tone.VARIABLE, CameraKind.VARIABLE),
    SIGNAL(Tone.SIGNAL, CameraKind.SIGNAL),
    ZONE(Tone.ZONE, CameraKind.ZONE),
    RADIO(Tone.RADIO),
    SIGN(Tone.NOTICE),
    SPEEDING(Tone.SPEEDING),
    ACCIDENT(Tone.ACCIDENT, CameraKind.ACCIDENT),
    HAZARD(Tone.HAZARD, CameraKind.HAZARD),
    JAM(Tone.JAM, CameraKind.JAM),
    WORKS(Tone.WORKS, CameraKind.WORKS),
    CLOSED(Tone.CLOSED, CameraKind.CLOSED),
    GPS(Tone.PROBLEM),
    DASHCAM(Tone.DASHCAM, spoken = false);

    /** Without a recorded voice there is nothing to choose it for. */
    val levels: List<AlertLevel> get() = AlertLevel.entries.filter { spoken || it != AlertLevel.VOICE }
    val defaultLevel: AlertLevel get() = levels.first()

    /** About someone who may be measuring or watching here. It is told only once, so nothing may cut it off. */
    val mustBeHeard: Boolean get() = if (kind != null) !kind.isTraffic else this == RADIO || this == SIGN

    companion object {
        fun of(kind: CameraKind): AlertType = entries.first { it.kind == kind }

        /** Then nothing ahead does not mean that there is no camera. */
        fun someCamerasOff(level: (AlertType) -> AlertLevel): Boolean =
            entries.any { it.kind?.isTraffic == false && level(it) == AlertLevel.OFF }
    }
}

/** What the card is about, which decides its picture. */
val Banner.type: AlertType
    get() = when (slot) {
        Banner.Slot.SPEEDING -> AlertType.SPEEDING
        Banner.Slot.RADIO -> AlertType.RADIO
        Banner.Slot.SIGN -> AlertType.SIGN
        Banner.Slot.GPS -> AlertType.GPS
        Banner.Slot.PROBLEM -> AlertType.DASHCAM
        Banner.Slot.CAMERA, Banner.Slot.SECTION, Banner.Slot.REPORT -> AlertType.of(kind ?: CameraKind.SPOT)
    }
