package com.ambry.radarwatch.data

import android.content.Context
import android.content.SharedPreferences
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.Display
import com.ambry.radarwatch.core.Language
import com.ambry.radarwatch.core.MapColors
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.SpeedingAlarm
import com.ambry.radarwatch.core.Texts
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

    /** One of [AlertEngine.WARN_METERS]. */
    var warnMeters by number(0)

    /** One of [SpeedingAlarm.MARGINS]. */
    var speedingMargin by number(0)

    /** One of [Options.VOLUMES]. */
    var volume by number(100)
    var quietAtLimit by flag(false)
    var warnSignals by flag(true)
    var warnZones by flag(true)

    /** Code of the group that shares patrols, empty without one. */
    var group by text("")

    private var languageName by text("")
    private var turnName by text("")
    private var colorsName by text("")
    private var headingUp by flag(true)
    private var autoZoom by flag(true)
    private var tiles by flag(false)

    var display: Display
        get() = Display(
            Language.entries.find { it.name == languageName } ?: Language.AUTO,
            Turn.entries.find { it.name == turnName } ?: Turn.AUTO,
            MapColors.entries.find { it.name == colorsName } ?: MapColors.DARK,
            headingUp, autoZoom, tiles,
        )
        set(value) {
            languageName = value.language.name
            turnName = value.turn.name
            colorsName = value.colors.name
            headingUp = value.headingUp
            autoZoom = value.autoZoom
            tiles = value.tiles
            applyLanguage()
        }

    /** Bluetooth address of the linked phone, empty without one. */
    var linkAddress by text("")

    /** This phone only controls the other one. */
    var controller by flag(false)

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
