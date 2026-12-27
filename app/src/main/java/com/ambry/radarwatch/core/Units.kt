package com.ambry.radarwatch.core

import kotlin.math.roundToInt

/** Everything is counted in metres and km/h and only shown in the units of the road signs. */
object Units {
    /** Set by the settings, which every part of the app opens first. */
    @Volatile var country = ""

    val imperial: Boolean get() = usesMiles(country)

    fun usesMiles(country: String): Boolean = country in MILES

    val speed: String get() = if (imperial) "mph" else "km/h"

    fun speed(kph: Int): Int = speed(kph.toDouble())
    fun speed(kph: Double): Int = (if (imperial) kph / KPH_PER_MPH else kph).roundToInt()

    /** [step] metres is how finely the distance is told. */
    fun distance(meters: Double, step: Int = 10): String {
        if (!imperial) return "${(meters / step).roundToInt() * step} m"
        val miles = meters / METERS_PER_MILE
        if (miles >= 0.2) return "${(miles * 10).roundToInt() / 10.0} mi".replace(".0 ", " ")
        val smallStep = maxOf(step, 50)
        return if (country == "US") "${(meters / 0.3048 / smallStep).roundToInt() * smallStep} ft" else "${(meters / 0.9144 / smallStep).roundToInt() * smallStep} yd"
    }

    const val KPH_PER_MPH = 1.609344
    const val METERS_PER_MILE = 1_609.344

    /** Countries and islands whose signs show miles per hour. */
    private val MILES = setOf(
        "US", "GB", "PR", "GU", "VI", "AS", "MP", "LR", "BS", "BZ", "KY", "VG", "TC", "AI", "MS", "AG", "DM", "GD", "KN", "LC", "VC", "WS",
        "FK", "SH", "JE", "GG", "IM",
    )
}
