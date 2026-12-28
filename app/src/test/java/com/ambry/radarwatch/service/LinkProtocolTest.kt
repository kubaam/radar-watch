package com.ambry.radarwatch.service

import com.ambry.radarwatch.core.AlertLevel
import com.ambry.radarwatch.core.AlertType
import com.ambry.radarwatch.core.Banner
import com.ambry.radarwatch.core.CameraAhead
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.SpeedCamera
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class LinkProtocolTest {
    private val near = SpeedCamera("osm", "1", CameraKind.SECTION, 50.001, 14.5, limitKph = 80)
    private val far = SpeedCamera("osm", "2", CameraKind.SPOT, 50.1, 14.5)

    @Test
    fun `the other phone sees the same screen`() {
        val sent = Snapshot(
            WatchState(
                mode = Mode.DRIVING, fix = Fix(50.0, 14.5, 25.0, 359.5, timeMs = 0), ahead = listOf(CameraAhead(near, 111.0)),
                around = listOf(near), inSection = true, sectionLimitKph = 80, roadLimitKph = 90, noData = true, gpsOff = true, signCameraOn = true,
                cameraCount = 1234, camerasCheckedMs = 1_700_000_000_000, hiddenCount = 3, nearby = near, groupOnline = true, updating = true, eventVersion = 7, legalWarning = "Pozor",
                banners = listOf(Banner(Banner.Slot.CAMERA, "Radar za 300 m", "vlevo", CameraKind.SPOT, 50, 40, urgent = true), Banner(Banner.Slot.GPS, "Ztracen signál GPS")),
                internet = "Bluetooth",
                dashcamRecording = true, dashcamBufferSeconds = 60, dashcamSavedCount = 2, dashcamSaving = true, dashcamStalled = true,
            ),
            Options(
                watching = true, sound = SoundMode.BEEP, warnMeters = 700, speedingMargin = 10, screen = ScreenMode.DRIVE, radio = true, signs = true,
                dashcam = true, dashcamMinutes = 5, dashcamAudio = true, root = true, monitor = true,
                backgroundLocation = false, appReports = true, volume = 40, quietAtLimit = true, levels = mapOf(AlertType.SIGNAL to AlertLevel.OFF, AlertType.PATROL to AlertLevel.BEEP), group = "RW-abc",
            ),
            listOf(1_700_000_000_000 to "Řádek\n„s uvozovkami“"), "Zpráva", "1.3.0",
        )
        val line = sent.encode()
        assertFalse("One message must stay on one line", '\n' in line)
        assertEquals(sent, decodeSnapshot(line))
    }

    @Test
    fun `empty state and distant cameras`() {
        val empty = Snapshot(WatchState(), Options())
        assertEquals(empty, decodeSnapshot(empty.encode()))
        val standing = Snapshot(WatchState(fix = Fix(50.0, 14.5, 0.0, null, timeMs = 0), around = listOf(near, far)), Options())
        assertEquals(standing.copy(state = standing.state.copy(around = listOf(near))), decodeSnapshot(standing.encode()))
    }

    @Test
    fun `phones with different versions understand each other`() {
        val old = decodeSnapshot(OLD)
        assertEquals(ScreenMode.DRIVE, old.options.screen)
        assertEquals(null, old.version)
        assertEquals("tells that the phone cannot hide places on command", null, old.state.hiddenCount)
        assertEquals("", old.options.group)
        assertEquals("not the same as never checked", null, old.state.camerasCheckedMs)
        assertEquals(0L, decodeSnapshot(Snapshot(WatchState(camerasCheckedMs = 0), Options()).encode()).state.camerasCheckedMs)

        val sent = JSONObject(Snapshot(WatchState(), Options()).encode())
        val wanted = JSONObject(OLD)
        val optional = setOf("fix", "around", "average", "sectionLimit", "roadLimit", "legal", "internet", "message")
        assertEquals(emptySet<String>(), wanted.keySet() - optional - sent.keySet())
        assertEquals(emptySet<String>(), wanted.getJSONObject("options").keySet() - sent.getJSONObject("options").keySet())

        val newer = JSONObject(OLD).put("hologram", true)
        newer.getJSONObject("options").put("screen", "HOLOGRAM").put("sound", "SMELL").remove("warn")
        newer.getJSONArray("ahead").getJSONObject(0).put("kind", "DRONE")
        val read = decodeSnapshot(newer.toString())
        assertEquals(ScreenMode.MANUAL, read.options.screen)
        assertEquals(CameraKind.SPOT, read.state.ahead.single().camera.kind)
    }

    @Test
    fun `garbage is refused`() {
        assertThrows(JSONException::class.java) { decodeSnapshot("{}") }
    }

    private companion object {
        /** Never edit: this is what a phone with version 1.2.0 really sends and needs to receive. */
        const val OLD = """{"mode":"DRIVING","fix":[50.0,14.5,25.0,359.5],"around":[],"ahead":[{"source":"osm","ref":"1","kind":"SECTION","lat":50.001,"lon":14.5,"limit":80,"m":111}],"average":81.5,"sectionLimit":80,"roadLimit":90,"gpsOff":false,"signCamera":true,"cameras":1234,"updating":false,"eventVersion":7,"legal":"Pozor","internet":"Bluetooth","recording":true,"buffer":60,"saved":2,"saving":false,"options":{"watching":true,"sound":"BEEP","warn":700,"speeding":10,"screen":"DRIVE","radio":true,"signs":true,"dashcam":true,"minutes":5,"audio":true,"root":true,"monitor":true,"background":false,"reports":true},"events":[{"at":1700000000000,"text":"Radar"}],"message":"Zpráva"}"""
    }

    @Test
    fun `traffic reaches a new phone and an old one does not take it for a camera`() {
        val jam = SpeedCamera("live", "JAM,50.0005,14.5", CameraKind.JAM, 50.0005, 14.5)
        val state = WatchState(
            mode = Mode.DRIVING, fix = Fix(50.0, 14.5, 25.0, 0.0, timeMs = 0), nearby = jam,
            ahead = listOf(CameraAhead(jam, 55.0), CameraAhead(near, 111.0)), around = listOf(near, jam),
        )
        val line = Snapshot(state, Options()).encode()
        assertEquals(state, decodeSnapshot(line).state)
        val json = JSONObject(line)
        assertEquals(1, json.getJSONArray("ahead").length())
        assertEquals(1, json.getJSONArray("around").length())
        assertFalse(json.has("nearby"))
    }
}
