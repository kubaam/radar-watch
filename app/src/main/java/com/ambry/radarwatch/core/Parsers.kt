package com.ambry.radarwatch.core

import org.json.JSONArray
import org.json.JSONObject

data class GeoBox(val south: Double, val west: Double, val north: Double, val east: Double) {
    operator fun contains(point: Pair<Double, Double>): Boolean =
        point.first in south..north && point.second in west..east
}

object Parsers {
    const val SOURCE_MAPATLAS = "mapatlas"
    const val SOURCE_OSM = "osm"
    const val SOURCE_MOST = "most"

    /**
     * MapAtlas Camera Index GeoJSON, one file per country. Checked against OpenStreetMap relations,
     * `facingDeg` points along the measured traffic only about half the time and against it otherwise,
     * so it is used as the axis of the road. In countries with miles `limitKph` in fact holds miles per hour, and
     * traffic lights without a limit carry 140 everywhere.
     */
    fun mapAtlas(json: String): List<SpeedCamera> {
        val root = JSONObject(json)
        val miles = Units.usesMiles(root.optString("region"))
        return root.getJSONArray("features").objects().mapNotNull { feature ->
            val position = feature.getJSONObject("geometry").getJSONArray("coordinates")
            val properties = feature.getJSONObject("properties")
            camera(
                source = SOURCE_MAPATLAS,
                ref = properties.getString("ref"),
                kind = when (properties.optString("class")) {
                    "corridor" -> CameraKind.SECTION
                    "signal" -> CameraKind.SIGNAL
                    "adaptive" -> CameraKind.VARIABLE
                    else -> CameraKind.SPOT
                },
                at = GeoPoint(position.getDouble(1), position.getDouble(0)),
                limitKph = (properties.intOrNull("limitKph") ?: properties.intOrNull("limitMaxKph"))
                    ?.takeUnless { it == NO_LIMIT && properties.optString("class") == "signal" }
                    ?.let { if (miles) (it * Units.KPH_PER_MPH).toInt() else it },
                travelDeg = properties.intOrNull("facingDeg"),
                eitherWay = true,
            )
        }
    }

    /**
     * GeoJSON of the city of Most. The city moves its radars between these places, so the ones out
     * of use at the moment count too.
     */
    fun most(json: String): List<SpeedCamera> =
        JSONObject(json).getJSONArray("features").objects().mapNotNull { feature ->
            val position = feature.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
            val properties = feature.getJSONObject("properties")
            camera(
                SOURCE_MOST, properties.getInt("OBJECTID").toString(), CameraKind.SPOT,
                GeoPoint(position.getDouble(1), position.getDouble(0)), null,
                properties.intOrNull("SMER"), eitherWay = true,
            )
        }

    /**
     * Overpass JSON with `highway=speed_camera` nodes and `type=enforcement` relations.
     *
     * Relations say exactly which traffic is measured, so their cameras replace the bare nodes.
     * A node's own `direction` tag is reversed in about a fifth of the Czech data: axis only.
     */
    fun overpass(json: String): List<SpeedCamera> {
        val root = JSONObject(json)
        // Overpass reports timeouts inside an otherwise valid answer; a partial list must not replace good data.
        root.optString("remark").takeIf { "error" in it }?.let { throw IllegalStateException("Overpass: $it") }
        val elements = root.getJSONArray("elements").objects()
        val nodes = elements.filter { it.getString("type") == "node" }.associateBy { it.getLong("id") }
        val fromRelations = mutableListOf<SpeedCamera>()
        val replaced = mutableSetOf<Long>()
        for (relation in elements.filter { it.getString("type") == "relation" }) {
            val members = relation.optJSONArray("members")?.objects().orEmpty()
                .filter { it.getString("type") == "node" }
                .mapNotNull { member -> nodes[member.getLong("ref")]?.let { member.optString("role") to it } }
                .groupBy({ it.first }, { it.second })
            val cameras = enforcement(relation, members)
            if (cameras.isEmpty()) continue
            fromRelations += cameras
            members["device"]?.forEach { replaced += it.getLong("id") }
        }
        val fromNodes = nodes.values.mapNotNull { node ->
            val tags = node.optJSONObject("tags") ?: return@mapNotNull null
            if (tags.optString("highway") != "speed_camera" || node.getLong("id") in replaced) return@mapNotNull null
            camera(
                source = SOURCE_OSM,
                ref = "n${node.getLong("id")}",
                kind = kind(tags),
                at = node.point(),
                limitKph = speed(tags.optString("maxspeed")),
                travelDeg = direction(tags.optString("camera:direction").ifEmpty { tags.optString("direction") }),
                eitherWay = true,
            )
        }
        return fromRelations + fromNodes
    }

    private fun enforcement(relation: JSONObject, members: Map<String, List<JSONObject>>): List<SpeedCamera> {
        val tags = relation.optJSONObject("tags") ?: return emptyList()
        val kind = tags.optString("enforcement")
        if (kind !in SPEED_ENFORCEMENT) return emptyList()
        val from = members["from"]?.firstOrNull()?.point() ?: return emptyList()
        val to = members["to"]?.firstOrNull()?.point()
        val limit = speed(tags.optString("maxspeed"))
        val devices = members["device"].orEmpty()
        val ref = "r${relation.getLong("id")}"

        if (kind == "average_speed" || (kind == "maxspeed" && devices.isEmpty())) {
            if (to == null) return emptyList()
            val section = kind == "average_speed"
            return listOfNotNull(
                camera(
                    SOURCE_OSM, ref, if (section) CameraKind.SECTION else CameraKind.ZONE, from, limit,
                    course(from, to), end = to.takeIf { section },
                ),
            )
        }
        return devices.mapNotNull { device ->
            val at = device.point()
            val deviceLimit = limit ?: device.optJSONObject("tags")?.let { speed(it.optString("maxspeed")) }
            camera(SOURCE_OSM, "$ref-${device.getLong("id")}", kind(tags), at, deviceLimit, course(from, at) ?: to?.let { course(from, it) })
        }
    }

    private fun camera(
        source: String, ref: String, kind: CameraKind, at: GeoPoint, limitKph: Int?, travelDeg: Int?,
        eitherWay: Boolean = false, end: GeoPoint? = null,
    ): SpeedCamera? {
        if (at.lat !in -90.0..90.0 || at.lon !in -180.0..180.0) return null
        return SpeedCamera(
            source, ref, kind, at.lat, at.lon,
            limitKph?.takeIf { it in 5..160 }, travelDeg?.mod(360), eitherWay, end,
        )
    }

    /** Null when the points are too close together to give a meaningful direction. */
    private fun course(from: GeoPoint, to: GeoPoint): Int? =
        if (distanceMeters(from.lat, from.lon, to.lat, to.lon) < 15) null
        else bearingDegrees(from.lat, from.lon, to.lat, to.lon).toInt()

    private fun kind(tags: JSONObject): CameraKind = when (tags.optString("enforcement")) {
        "average_speed" -> CameraKind.SECTION
        "traffic_signals" -> CameraKind.SIGNAL
        else -> CameraKind.SPOT
    }

    private fun speed(value: String): Int? =
        if (value.endsWith("mph")) value.removeSuffix("mph").trim().toDoubleOrNull()?.times(Units.KPH_PER_MPH)?.toInt()
        else value.trim().toIntOrNull()

    private fun direction(value: String): Int? =
        value.toDoubleOrNull()?.toInt()
            ?: COMPASS.indexOf(value.uppercase()).takeIf { it >= 0 }?.let { (it * 22.5).toInt() }

    private fun JSONObject.point() = GeoPoint(getDouble("lat"), getDouble("lon"))

    private fun JSONObject.intOrNull(key: String): Int? = if (isNull(key)) null else optInt(key)

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

    private const val NO_LIMIT = 140
    private val SPEED_ENFORCEMENT = setOf("maxspeed", "average_speed", "traffic_signals")
    private val COMPASS = listOf(
        "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW",
    )
}
