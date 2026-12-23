package com.ambry.radarwatch.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What only the user knows and no download can bring back: own reports and the ids of hidden places. */
data class Backup(val reports: List<SpeedCamera>, val hidden: Set<String>) {
    fun encode(): String = JSONObject().apply {
        put("format", FORMAT)
        put("version", VERSION)
        put(
            "reports",
            JSONArray(
                reports.map {
                    JSONObject().put("ref", it.ref).put("lat", it.lat).put("lon", it.lon).put("travel", it.travelDeg)
                },
            ),
        )
        put("hidden", JSONArray(hidden.toList()))
    }.toString(2)

    companion object {
        const val SOURCE_USER = "user"
        const val MAX_BYTES = 1024 * 1024
        private const val FORMAT = "radar-watch-backup"
        private const val VERSION = 1
        private const val MAX_ITEMS = 10_000

        /** Throws [JSONException] for anything that is not a complete and valid backup. */
        fun decode(text: String): Backup {
            val json = JSONObject(text)
            if (json.getString("format") != FORMAT) throw JSONException("Not a backup of Radar Watch")
            if (json.getInt("version") != VERSION) throw JSONException("Backup version ${json.getInt("version")} is not supported")
            val reports = json.getJSONArray("reports")
            val hidden = json.getJSONArray("hidden")
            if (reports.length() + hidden.length() > MAX_ITEMS) throw JSONException("Too many places in the backup")
            return Backup(
                (0 until reports.length()).map { report(reports.getJSONObject(it)) },
                (0 until hidden.length()).map(hidden::getString).toSet(),
            )
        }

        private fun report(json: JSONObject): SpeedCamera {
            val ref = json.getString("ref")
            val lat = json.getDouble("lat")
            val lon = json.getDouble("lon")
            val travel = if (json.has("travel")) json.getInt("travel") else null
            val valid = ref.toLongOrNull() != null && lat in -90.0..90.0 && lon in -180.0..180.0 && (travel == null || travel in 0..359)
            if (!valid) throw JSONException("Invalid report $ref")
            return SpeedCamera(SOURCE_USER, ref, CameraKind.REPORTED, lat, lon, travelDeg = travel)
        }
    }
}
