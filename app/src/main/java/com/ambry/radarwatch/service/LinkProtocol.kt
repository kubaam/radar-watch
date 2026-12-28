package com.ambry.radarwatch.service

import com.ambry.radarwatch.core.AlertLevel
import com.ambry.radarwatch.core.AlertType
import com.ambry.radarwatch.core.Banner
import com.ambry.radarwatch.core.CameraAhead
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.Measured
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.Side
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
    /** Version of the app that sent this. */
    val version: String? = null,
)

private const val AROUND_METERS = 3_000.0

fun Snapshot.encode(): String = JSONObject().apply {
    put("mode", state.mode.name)
    state.fix?.let { fix ->
        put("fix", JSONArray(listOf(fix.lat, fix.lon, fix.speedMps, fix.bearing ?: -1.0)))
        val (traffic, around) = state.around.filter { distanceMeters(fix.lat, fix.lon, it.lat, it.lon) < AROUND_METERS }.partition { it.kind.isTraffic }
        put("around", JSONArray(around.map { it.encode() }))
        put("trafficAround", JSONArray(traffic.map { it.encode() }))
    }
    // Versions up to 1.5.0 show every kind they do not know as a speed camera, so traffic goes where they do not look.
    val (traffic, ahead) = state.ahead.partition { it.camera.kind.isTraffic }
    put("ahead", JSONArray(ahead.map { it.encode() }))
    put("trafficAhead", JSONArray(traffic.map { it.encode() }))
    put("inSection", state.inSection)
    put("sectionLimit", state.sectionLimitKph)
    put("roadLimit", state.roadLimitKph)
    put("noData", state.noData)
    put("gpsOff", state.gpsOff)
    put("signCamera", state.signCameraOn)
    put("cameras", state.cameraCount)
    put("camerasChecked", state.camerasCheckedMs)
    put("hidden", state.hiddenCount)
    put(if (state.nearby?.kind?.isTraffic == true) "trafficNearby" else "nearby", state.nearby?.encode())
    put("groupOnline", state.groupOnline)
    put("updating", state.updating)
    put("eventVersion", state.eventVersion)
    put("legal", state.legalWarning)
    put("banners", JSONArray(state.banners.map { it.encode() }))
    put("internet", state.internet)
    put("recording", state.dashcamRecording)
    put("buffer", state.dashcamBufferSeconds)
    put("saved", state.dashcamSavedCount)
    put("saving", state.dashcamSaving)
    put("stalled", state.dashcamStalled)
    put("options", options.encode())
    put("events", JSONArray(events.map { (at, text) -> JSONObject().put("at", at).put("text", text) }))
    put("message", message)
    put("version", version)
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
    put("volume", volume)
    put("quiet", quietAtLimit)
    put("levels", JSONObject().apply { for ((type, level) in levels) put(type.name, level.name) })
    // For a linked phone with 1.7.2 or older.
    put("signals", level(AlertType.SIGNAL) != AlertLevel.OFF)
    put("zones", level(AlertType.ZONE) != AlertLevel.OFF)
    put("traffic", level(AlertType.HAZARD) != AlertLevel.OFF)
    put("group", group)
}

private fun JSONObject.levels(): Map<AlertType, AlertLevel> = AlertType.entries.mapNotNull { type ->
    type.levels.find { it.name == optString(type.name) }?.let { type to it }
}.toMap()

private fun Banner.encode() = JSONObject().apply {
    put("slot", slot.name)
    put("title", title)
    put("text", text)
    put("kind", kind?.name)
    put("limit", limitKph)
    put("progress", progress)
    put("urgent", urgent)
}

/** Null for a slot that this version does not know. */
private fun JSONObject.banner(): Banner? {
    val slot = Banner.Slot.entries.find { it.name == optString("slot") } ?: return null
    return Banner(
        slot = slot,
        title = optString("title"),
        text = optString("text"),
        kind = CameraKind.entries.find { it.name == optString("kind") },
        limitKph = optionalInt("limit"),
        progress = optionalInt("progress"),
        urgent = optBoolean("urgent"),
    )
}

private fun CameraAhead.encode() = camera.encode().put("m", distance).put("side", side?.name).put("measured", measured.name)

private fun SpeedCamera.encode() = JSONObject().apply {
    put("source", source)
    put("ref", ref)
    put("kind", kind.name)
    put("lat", lat)
    put("lon", lon)
    put("limit", limitKph)
}

/**
 * The phones update at different times, so whatever the other version does not know gets its default. For the
 * same reason a key must never be removed or change its meaning. Throws [JSONException] for anything else.
 */
fun decodeSnapshot(line: String): Snapshot {
    val json = JSONObject(line)
    val ahead = (json.getJSONArray("ahead").objects() + json.optJSONArray("trafficAhead")?.objects().orEmpty()).map { CameraAhead(it.camera(), it.getDouble("m"), Side.entries.find { side -> side.name == it.optString("side") }, it.choice("measured", Measured.UNKNOWN)) }
        .sortedBy { it.distance }
    val state = WatchState(
        mode = json.choice("mode", Mode.DRIVING),
        fix = json.optJSONArray("fix")?.let { fix ->
            Fix(fix.getDouble(0), fix.getDouble(1), fix.getDouble(2), fix.getDouble(3).takeIf { it >= 0 }, timeMs = 0)
        },
        ahead = ahead,
        around = listOf("around", "trafficAround").flatMap { json.optJSONArray(it)?.objects().orEmpty() }.map { it.camera() },
        inSection = json.optBoolean("inSection") || json.has("sectionLimit"),
        sectionLimitKph = json.optionalInt("sectionLimit"),
        roadLimitKph = json.optionalInt("roadLimit"),
        noData = json.optBoolean("noData"),
        gpsOff = json.optBoolean("gpsOff"),
        signCameraOn = json.optBoolean("signCamera"),
        cameraCount = json.optInt("cameras"),
        camerasCheckedMs = if (json.has("camerasChecked")) json.getLong("camerasChecked") else null,
        hiddenCount = json.optionalInt("hidden"),
        nearby = (json.optJSONObject("nearby") ?: json.optJSONObject("trafficNearby"))?.camera(),
        groupOnline = json.optBoolean("groupOnline"),
        updating = json.optBoolean("updating"),
        eventVersion = json.optInt("eventVersion"),
        legalWarning = json.optionalText("legal"),
        banners = json.optJSONArray("banners")?.objects().orEmpty().mapNotNull { it.banner() },
        internet = json.optionalText("internet"),
        dashcamRecording = json.optBoolean("recording"),
        dashcamBufferSeconds = json.optInt("buffer"),
        dashcamSavedCount = json.optInt("saved"),
        dashcamSaving = json.optBoolean("saving"),
        dashcamStalled = json.optBoolean("stalled"),
    )
    val default = Options()
    val options = json.getJSONObject("options").let {
        Options(
            watching = it.optBoolean("watching", default.watching),
            sound = it.choice("sound", default.sound),
            warnMeters = it.optInt("warn", default.warnMeters),
            speedingMargin = it.optInt("speeding", default.speedingMargin),
            screen = it.choice("screen", default.screen),
            radio = it.optBoolean("radio", default.radio),
            signs = it.optBoolean("signs", default.signs),
            dashcam = it.optBoolean("dashcam", default.dashcam),
            dashcamMinutes = it.optInt("minutes", default.dashcamMinutes),
            dashcamAudio = it.optBoolean("audio", default.dashcamAudio),
            root = it.optBoolean("root", default.root),
            monitor = it.optBoolean("monitor", default.monitor),
            backgroundLocation = it.optBoolean("background", default.backgroundLocation),
            appReports = it.optBoolean("reports", default.appReports),
            volume = it.optInt("volume", default.volume),
            quietAtLimit = it.optBoolean("quiet", default.quietAtLimit),
            levels = it.optJSONObject("levels")?.levels().orEmpty(),
            group = it.optString("group", default.group),
        )
    }
    val events = json.getJSONArray("events").objects().map { it.getLong("at") to it.getString("text") }
    return Snapshot(state, options, events, json.optionalText("message"), json.optionalText("version"))
}

private fun JSONObject.camera() = SpeedCamera(
    getString("source"), getString("ref"), choice("kind", CameraKind.SPOT),
    getDouble("lat"), getDouble("lon"), optionalInt("limit"),
)

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
private inline fun <reified T : Enum<T>> JSONObject.choice(key: String, unknown: T): T =
    enumValues<T>().find { it.name == optString(key) } ?: unknown

private fun JSONObject.optionalInt(key: String): Int? = if (has(key)) getInt(key) else null
private fun JSONObject.optionalText(key: String): String? = if (has(key)) getString(key) else null
