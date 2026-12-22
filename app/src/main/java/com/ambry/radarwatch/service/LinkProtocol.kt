package com.ambry.radarwatch.service

import com.ambry.radarwatch.core.CameraAhead
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.SpeedCamera
import com.ambry.radarwatch.core.distanceMeters
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What the dash phone shows, sent to the controlling phone as one line of JSON. */
data class Snapshot(
    val state: WatchState,
    val options: Options,
    val events: List<Pair<Long, String>> = emptyList(),
    val message: String? = null,
)

private const val AROUND_METERS = 3_000.0

fun Snapshot.encode(): String = JSONObject().apply {
    put("mode", state.mode.name)
    state.fix?.let { fix ->
        put("fix", JSONArray(listOf(fix.lat, fix.lon, fix.speedMps, fix.bearing ?: -1.0)))
        put("around", JSONArray(state.around.filter { distanceMeters(fix.lat, fix.lon, it.lat, it.lon) < AROUND_METERS }.map { it.encode() }))
    }
    put("ahead", JSONArray(state.ahead.map { it.camera.encode().put("m", it.distance) }))
    put("average", state.sectionAverageKph)
    put("sectionLimit", state.sectionLimitKph)
    put("sectionAdvice", state.sectionAdviceKph)
    put("roadLimit", state.roadLimitKph)
    put("gpsOff", state.gpsOff)
    put("signCamera", state.signCameraOn)
    put("cameras", state.cameraCount)
    put("updating", state.updating)
    put("eventVersion", state.eventVersion)
    put("legal", state.legalWarning)
    put("internet", state.internet)
    put("recording", state.dashcamRecording)
    put("buffer", state.dashcamBufferSeconds)
    put("saved", state.dashcamSavedCount)
    put("saving", state.dashcamSaving)
    put("options", options.encode())
    put("events", JSONArray(events.map { (at, text) -> JSONObject().put("at", at).put("text", text) }))
    put("message", message)
}.toString()

private fun Options.encode() = JSONObject().apply {
    put("watching", watching)
    put("sound", sound.name)
    put("warn", warnMeters)
    put("speeding", speedingMargin)
    put("screen", screen.name)
    put("radio", radio)
    put("signs", signs)
    put("dashcam", dashcam)
    put("minutes", dashcamMinutes)
    put("audio", dashcamAudio)
    put("root", root)
    put("monitor", monitor)
    put("background", backgroundLocation)
    put("reports", appReports)
}

private fun SpeedCamera.encode() = JSONObject().apply {
    put("source", source)
    put("ref", ref)
    put("kind", kind.name)
    put("lat", lat)
    put("lon", lon)
    put("limit", limitKph)
}

/** Throws [JSONException] or [IllegalArgumentException] when the other phone runs an incompatible version. */
fun decodeSnapshot(line: String): Snapshot {
    val json = JSONObject(line)
    val ahead = json.getJSONArray("ahead").objects().map { CameraAhead(it.camera(), it.getDouble("m")) }
    val state = WatchState(
        mode = Mode.valueOf(json.getString("mode")),
        fix = json.optJSONArray("fix")?.let { fix ->
            Fix(fix.getDouble(0), fix.getDouble(1), fix.getDouble(2), fix.getDouble(3).takeIf { it >= 0 }, timeMs = 0)
        },
        ahead = ahead,
        around = json.optJSONArray("around")?.objects().orEmpty().map { it.camera() },
        sectionAverageKph = if (json.has("average")) json.getDouble("average") else null,
        sectionLimitKph = json.optionalInt("sectionLimit"),
        sectionAdviceKph = json.optionalInt("sectionAdvice"),
        roadLimitKph = json.optionalInt("roadLimit"),
        gpsOff = json.getBoolean("gpsOff"),
        signCameraOn = json.getBoolean("signCamera"),
        cameraCount = json.getInt("cameras"),
        updating = json.getBoolean("updating"),
        eventVersion = json.getInt("eventVersion"),
        legalWarning = json.optionalText("legal"),
        internet = json.optionalText("internet"),
        dashcamRecording = json.getBoolean("recording"),
        dashcamBufferSeconds = json.getInt("buffer"),
        dashcamSavedCount = json.getInt("saved"),
        dashcamSaving = json.getBoolean("saving"),
    )
    val options = json.getJSONObject("options").let {
        Options(
            watching = it.getBoolean("watching"),
            sound = SoundMode.valueOf(it.getString("sound")),
            warnMeters = it.getInt("warn"),
            speedingMargin = it.getInt("speeding"),
            screen = ScreenMode.valueOf(it.getString("screen")),
            radio = it.getBoolean("radio"),
            signs = it.getBoolean("signs"),
            dashcam = it.getBoolean("dashcam"),
            dashcamMinutes = it.getInt("minutes"),
            dashcamAudio = it.getBoolean("audio"),
            root = it.getBoolean("root"),
            monitor = it.getBoolean("monitor"),
            backgroundLocation = it.getBoolean("background"),
            appReports = it.getBoolean("reports"),
        )
    }
    val events = json.getJSONArray("events").objects().map { it.getLong("at") to it.getString("text") }
    return Snapshot(state, options, events, json.optionalText("message"))
}

private fun JSONObject.camera() = SpeedCamera(
    getString("source"), getString("ref"), CameraKind.valueOf(getString("kind")),
    getDouble("lat"), getDouble("lon"), optionalInt("limit"),
)

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
private fun JSONObject.optionalInt(key: String): Int? = if (has(key)) getInt(key) else null
private fun JSONObject.optionalText(key: String): String? = if (has(key)) getString(key) else null
