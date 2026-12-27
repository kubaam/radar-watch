package com.ambry.radarwatch.core

import kotlin.math.hypot

/** A sign on the map, in pixels. */
data class Mark<T>(val item: T, val x: Float, val y: Float, val radius: Float)

/** Signs that would lie on top of each other are unreadable, so the first ones, the most important, push the others out. */
fun <T> withoutOverlaps(marks: List<Mark<T>>): List<Mark<T>> {
    val kept = mutableListOf<Mark<T>>()
    for (mark in marks) if (kept.none { hypot(it.x - mark.x, it.y - mark.y) < it.radius + mark.radius }) kept += mark
    return kept
}
