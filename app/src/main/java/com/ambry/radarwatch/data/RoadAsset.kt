package com.ambry.radarwatch.data

import android.content.Context
import com.ambry.radarwatch.core.RoadFile
import java.nio.channels.FileChannel

@Volatile private var opened: RoadFile? = null

/** Czech roads, mapped straight from the APK, so only the pages around the car take up memory. */
fun roadsOf(context: Context): RoadFile = opened ?: context.assets.openFd("limits_cz.bin").use { file ->
    file.createInputStream().use { RoadFile(it.channel.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.length)) }
}.also { opened = it }

data class Place(val lat: Double, val lon: Double, val rank: Int, val name: String)

@Volatile private var places: List<Place>? = null

/** Czech towns and villages, the biggest first. Blocks for a moment on the first call. */
fun placesOf(context: Context): List<Place> = places ?: context.assets.open("places_cz.tsv").bufferedReader().useLines { lines ->
    lines.map { line ->
        val (lat, lon, rank, name) = line.split('\t')
        Place(lat.toDouble(), lon.toDouble(), rank.toInt(), name)
    }.toList()
}.also { places = it }
