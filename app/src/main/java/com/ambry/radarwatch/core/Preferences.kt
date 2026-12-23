package com.ambry.radarwatch.core

enum class SoundMode { VOICE, BEEP, SILENT }

enum class Turn { AUTO, PORTRAIT, LANDSCAPE }

enum class MapColors { DARK, LIGHT, SYSTEM, SUN }

/** How this phone draws the screen. Unlike [Options] it is never shared with the linked phone. */
data class Display(
    val language: Language = Language.AUTO,
    val turn: Turn = Turn.AUTO,
    val colors: MapColors = MapColors.DARK,
    /** The map turns so that the car always goes up. */
    val headingUp: Boolean = true,
    /** Shows more of the road at a higher speed. */
    val autoZoom: Boolean = true,
    /** Tiles from openstreetmap.org under the roads, also in Czechia where the app has its own map. */
    val tiles: Boolean = false,
)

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
    /** Shows a small live picture of the rear camera in a corner while driving. */
    val dashcamPreview: Boolean = false,
    val root: Boolean = false,
    val monitor: Boolean = false,
    val backgroundLocation: Boolean = true,
    val appReports: Boolean = false,
    /** Percent. */
    val volume: Int = 100,
    /** Known cameras are only shown, without a sound, while the car keeps the limit. */
    val quietAtLimit: Boolean = false,
    val warnSignals: Boolean = true,
    val warnZones: Boolean = true,
    /** See [GroupCode]; empty without a group. */
    val group: String = "",
) {
    companion object {
        val VOLUMES = listOf(40, 70, 100)
    }
}
