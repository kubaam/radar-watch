package com.ambry.radarwatch.core

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Whether the sun is above the horizon, a minute or two accurate (low-precision formulas of the Astronomical Almanac). */
fun isSunUp(lat: Double, lon: Double, utcMs: Long): Boolean {
    fun rad(degrees: Double) = degrees * PI / 180
    val days = utcMs / 86_400_000.0 - DAYS_TO_J2000
    val anomaly = rad(357.529 + 0.98560028 * days)
    val longitude = rad(280.459 + 0.98564736 * days + 1.915 * sin(anomaly) + 0.020 * sin(2 * anomaly))
    val tilt = rad(23.439)
    val ascension = atan2(cos(tilt) * sin(longitude), cos(longitude))
    val declination = asin(sin(tilt) * sin(longitude))
    val hourAngle = rad((18.697374558 + 24.06570982441908 * days) * 15 + lon) - ascension
    val sinAltitude = sin(rad(lat)) * sin(declination) + cos(rad(lat)) * cos(declination) * cos(hourAngle)
    return sinAltitude > sin(rad(HORIZON_DEGREES))
}

/** From 1970 to noon of 1 January 2000. */
private const val DAYS_TO_J2000 = 10_957.5

/** The upper edge of the sun, lifted by refraction. */
private const val HORIZON_DEGREES = -0.833
