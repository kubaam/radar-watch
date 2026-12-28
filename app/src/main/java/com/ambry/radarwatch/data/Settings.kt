package com.ambry.radarwatch.data

import android.content.Context
import android.content.SharedPreferences
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.AlertLevel
import com.ambry.radarwatch.core.AlertType
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.Display
import com.ambry.radarwatch.core.Language
import com.ambry.radarwatch.core.MapColors
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.SpeedingAlarm
import com.ambry.radarwatch.core.Texts
import com.ambry.radarwatch.core.Units
import com.ambry.radarwatch.core.Turn
import java.util.Locale
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Kept in storage that is readable before the first unlock, so watching resumes right after a reboot. */
class Settings(context: Context) {
    private val prefs: SharedPreferences =
        context.createDeviceProtectedStorageContext().getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Whether the user wants the service running, also after a reboot. */
    var watching by flag(false)
    private val voice by flag(true)
    private var soundName by text("")
    private var screenName by text("")

    /** Versions up to 1.1 knew only voice on and off. */
    var sound: SoundMode
        get() = SoundMode.entries.find { it.name == soundName } ?: if (voice) SoundMode.VOICE else SoundMode.SILENT
        set(value) {
            soundName = value.name
        }

    var screen: ScreenMode
        get() = ScreenMode.entries.find { it.name == screenName } ?: ScreenMode.MANUAL
        set(value) {
            screenName = value.name
        }

    private var countryCode by text("")

    /** Where the car was last, two letters. */
    var country: String
        get() = countryCode
        set(value) {
            countryCode = value
            Units.country = value
        }

    /** One of [AlertEngine.WARN_METERS]. */
    var warnMeters by number(0)

    /** One of [SpeedingAlarm.MARGINS]. */
    var speedingMargin by number(0)

    /** One of [Options.VOLUMES]. */
    var volume by number(100)
    var quietAtLimit by flag(false)
    /** Set while Waze has its sound taken, so that it gets it back even when this app dies meanwhile. */
    var wazeMuted by flag(false)

    /** Versions up to 1.7.2 could only switch these three off. */
    private val warnSignals by flag(true)
    private val warnZones by flag(true)
    private val warnTraffic by flag(true)

    /** Only what the user changed. */
    val levels: Map<AlertType, AlertLevel>
        get() = AlertType.entries.mapNotNull { type -> chosenLevel(type)?.let { type to it } }.toMap()

    fun level(type: AlertType): AlertLevel = chosenLevel(type) ?: type.defaultLevel

    fun setLevel(type: AlertType, level: AlertLevel) = prefs.edit().putString("alert_${type.name}", level.name).apply()

    private fun chosenLevel(type: AlertType): AlertLevel? {
        prefs.getString("alert_${type.name}", null)?.let { name -> return type.levels.find { it.name == name } }
        val wanted = when {
            type == AlertType.SIGNAL -> warnSignals
            type == AlertType.ZONE -> warnZones
            type.kind?.isTraffic == true -> warnTraffic
            else -> true
        }
        return if (wanted) null else AlertLevel.OFF
    }

    /** Code of the group that shares patrols, empty without one. */
    var group by text("")

    private var languageName by text("")
    private var turnName by text("")
    private var colorsName by text("")
    private var headingUp by flag(true)
    private var autoZoom by flag(true)
    private var tiles by flag(false)
    private var panelPercent by number(100)
    private var panelRight by flag(false)
    private var iconPercent by number(100)
    private var towns by flag(true)
    private var rings by flag(true)
    private var reportButtons by flag(true)
    private var cameraWidth by number(232)
    private var cameraX by number(1_000)
    private var cameraY by number(280)
    private var cameraOpacity by number(100)
    private var roadPercent by number(100)
    private var rangePercent by number(100)
    private var smallRoads by flag(true)
    private var otherCameras by flag(true)
    private var details by flag(true)
    private var fullScreen by flag(false)
    private var wazeBeside by flag(false)
    private var keepOn by flag(true)

    var display: Display
        get() = Display(
            Language.entries.find { it.name == languageName } ?: Language.AUTO,
            Turn.entries.find { it.name == turnName } ?: Turn.AUTO,
            MapColors.entries.find { it.name == colorsName } ?: MapColors.DARK,
            headingUp, autoZoom, tiles,
            panelPercent.coerceIn(Display.PANEL_PERCENT), panelRight, iconPercent.coerceIn(Display.ICON_PERCENT), towns, rings, reportButtons,
            cameraWidth.coerceIn(Display.CAMERA_WIDTH), cameraX.coerceIn(0, 1_000), cameraY.coerceIn(0, 1_000),
            cameraOpacity.coerceIn(Display.CAMERA_OPACITY), roadPercent.coerceIn(Display.ROAD_PERCENT), rangePercent.coerceIn(Display.RANGE_PERCENT),
            smallRoads, otherCameras, details, fullScreen, keepOn, wazeBeside,
        )
        set(value) {
            languageName = value.language.name
            turnName = value.turn.name
            colorsName = value.colors.name
            headingUp = value.headingUp
            autoZoom = value.autoZoom
            tiles = value.tiles
            panelPercent = value.panelPercent
            panelRight = value.panelRight
            iconPercent = value.iconPercent
            towns = value.towns
            rings = value.rings
            reportButtons = value.reportButtons
            cameraWidth = value.cameraWidth
            cameraX = value.cameraX
            cameraY = value.cameraY
            cameraOpacity = value.cameraOpacity
            roadPercent = value.roadPercent
            rangePercent = value.rangePercent
            smallRoads = value.smallRoads
            otherCameras = value.otherCameras
            details = value.details
            fullScreen = value.fullScreen
            keepOn = value.keepOn
            wazeBeside = value.wazeBeside
            applyLanguage()
        }

    /** Bluetooth address of the linked phone, empty without one. */
    var linkAddress by text("")

    /** This phone only controls the other one. */
    var controller by flag(false)

    /** On the controlling phone: download clips from the dash phone. */
    var receiveClips by flag(true)
    private var clipsReceived by text("")

    fun hasReceived(clip: String): Boolean = clip in clipsReceived.split(',')

    /** Remembered even after the clip is deleted here, so that it does not come back. */
    fun addReceived(clip: String) {
        clipsReceived = (clipsReceived.split(',').filter { it.isNotEmpty() } + clip).takeLast(2_000).joinToString(",")
    }

    var radio by flag(true)
    var signs by flag(false)
    var root by flag(false)

    /** Capture all Wi-Fi traffic while driving; needs root and a Qualcomm chip, and turns Wi-Fi off meanwhile. */
    var monitor by flag(false)

    /** Rolling recording of the rear camera while driving. */
    var dashcam by flag(false)
    var dashcamAudio by flag(false)
    var dashcamMinutes by number(DashcamBufferPolicy.DEFAULT_BUFFER_MINUTES)
    var dashcamPreview by flag(false)

    /** When GitHub last answered about the latest version of the app. */
    var updateCheckedAt: Long
        get() = prefs.getLong("updateCheckedAt", 0)
        set(value) = prefs.edit().putLong("updateCheckedAt", value).apply()

    init {
        applyLanguage()
    }

    private fun applyLanguage() {
        Units.country = country
        Texts.english = display.language.isEnglish(Locale.getDefault().language)
    }

    private fun flag(default: Boolean) = object : ReadWriteProperty<Settings, Boolean> {
        override fun getValue(thisRef: Settings, property: KProperty<*>) = prefs.getBoolean(property.name, default)
        override fun setValue(thisRef: Settings, property: KProperty<*>, value: Boolean) =
            prefs.edit().putBoolean(property.name, value).apply()
    }

    private fun number(default: Int) = object : ReadWriteProperty<Settings, Int> {
        override fun getValue(thisRef: Settings, property: KProperty<*>) = prefs.getInt(property.name, default)
        override fun setValue(thisRef: Settings, property: KProperty<*>, value: Int) =
            prefs.edit().putInt(property.name, value).apply()
    }

    private fun text(default: String) = object : ReadWriteProperty<Settings, String> {
        override fun getValue(thisRef: Settings, property: KProperty<*>) = prefs.getString(property.name, default) ?: default
        override fun setValue(thisRef: Settings, property: KProperty<*>, value: String) =
            prefs.edit().putString(property.name, value).apply()
    }
}
