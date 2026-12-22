package com.ambry.radarwatch.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

const val METERS_PER_DEGREE = 111_195.0

private fun eastMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
    (lon2 - lon1) * METERS_PER_DEGREE * cos((lat1 + lat2) / 2 * PI / 180)

/** Flat-earth distance; the error is below 0.1 % at the ranges used here (tens of kilometres). */
fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
    hypot(eastMeters(lat1, lon1, lat2, lon2), (lat2 - lat1) * METERS_PER_DEGREE)

fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val degrees = atan2(eastMeters(lat1, lon1, lat2, lon2), (lat2 - lat1) * METERS_PER_DEGREE) * 180 / PI
    return (degrees + 360) % 360
}

/** Smallest angle between two bearings, 0..180. */
fun angleBetween(a: Double, b: Double): Double = abs((a - b + 540).mod(360.0) - 180)
