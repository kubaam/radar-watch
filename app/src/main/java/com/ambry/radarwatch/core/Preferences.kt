package com.ambry.radarwatch.core

enum class SoundMode { VOICE, BEEP, SILENT }

/** When the service lights the screen up and opens the app. */
enum class ScreenMode { MANUAL, ALERT, DRIVE }

/** Everything the user can switch, as shown on the screen of this phone or of the linked one. */
data class Options(
    val watching: Boolean = false,
    val sound: SoundMode = SoundMode.VOICE,
    /** 0 means by speed. */
    val warnMeters: Int = 0,
    /** One of [SpeedingAlarm.MARGINS]. */
    val speedingMargin: Int = 0,
    val screen: ScreenMode = ScreenMode.MANUAL,
    val radio: Boolean = false,
    val signs: Boolean = false,
    val dashcam: Boolean = false,
    val dashcamMinutes: Int = DashcamBufferPolicy.DEFAULT_BUFFER_MINUTES,
    val dashcamAudio: Boolean = false,
    val root: Boolean = false,
    val monitor: Boolean = false,
    val backgroundLocation: Boolean = true,
    val appReports: Boolean = false,
)
