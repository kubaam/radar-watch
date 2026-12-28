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
    /** Size of the panel with the speed and the buttons and of everything in it. */
    val panelPercent: Int = 100,
    /** In landscape on the right instead of on the left. */
    val panelRight: Boolean = false,
    /** Size of the cameras and patrols on the map. */
    val iconPercent: Int = 100,
    val towns: Boolean = true,
    val rings: Boolean = true,
    /** "Patrol here" and "Camera here". */
    val reportButtons: Boolean = true,
    /** Width of the live picture in dp and where it is, in thousandths of the free space from the left and from the top. */
    val cameraWidth: Int = 232,
    val cameraX: Int = 1_000,
    val cameraY: Int = 280,
    val cameraOpacity: Int = 100,
    val roadPercent: Int = 100,
    /** How far the map reaches compared with the usual. */
    val rangePercent: Int = 100,
    val smallRoads: Boolean = true,
    /** Also cameras that are not on the way. */
    val otherCameras: Boolean = true,
    /** Side of the road and measured direction on the sign. */
    val details: Boolean = true,
    /** Without the bars of the system. */
    val fullScreen: Boolean = false,
    /** The screen does not go dark while driving. */
    val keepOn: Boolean = true,
    /** Runs Waze while driving to read its warnings: unseen with root, in the other half of the screen without it. */
    val wazeBeside: Boolean = false,
) {
    /** Everything back to where and how large it was, the rest stays. */
    fun withDefaultLayout(): Display = Display().let {
        copy(
            panelPercent = it.panelPercent, panelRight = it.panelRight, iconPercent = it.iconPercent,
            cameraWidth = it.cameraWidth, cameraX = it.cameraX, cameraY = it.cameraY, cameraOpacity = it.cameraOpacity,
            roadPercent = it.roadPercent, rangePercent = it.rangePercent,
        )
    }

    companion object {
        val PANEL_PERCENT = 70..180
        val ICON_PERCENT = 60..200
        val CAMERA_WIDTH = 120..600
        val CAMERA_OPACITY = 30..100
        val ROAD_PERCENT = 50..200
        val RANGE_PERCENT = 50..250
    }
}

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
    /** Only what the user changed, see [level]. */
    val levels: Map<AlertType, AlertLevel> = emptyMap(),
    /** See [GroupCode]; empty without a group. */
    val group: String = "",
) {
    fun level(type: AlertType): AlertLevel = levels[type] ?: type.defaultLevel

    companion object {
        val VOLUMES = listOf(40, 70, 100)
    }
}
