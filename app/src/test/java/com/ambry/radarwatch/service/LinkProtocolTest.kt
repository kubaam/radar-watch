package com.ambry.radarwatch.service

import com.ambry.radarwatch.core.CameraAhead
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.SpeedCamera
import org.json.JSONException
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
                around = listOf(near), sectionAverageKph = 81.5, sectionLimitKph = 80, sectionAdviceKph = 72, roadLimitKph = 90, gpsOff = true, signCameraOn = true,
                cameraCount = 1234, updating = true, eventVersion = 7, legalWarning = "Pozor", internet = "Bluetooth",
                dashcamRecording = true, dashcamBufferSeconds = 60, dashcamSavedCount = 2, dashcamSaving = true,
            ),
            Options(
                watching = true, sound = SoundMode.BEEP, warnMeters = 700, speedingMargin = 10, screen = ScreenMode.DRIVE, radio = true, signs = true,
                dashcam = true, dashcamMinutes = 5, dashcamAudio = true, root = true, monitor = true,
                backgroundLocation = false, appReports = true,
            ),
            listOf(1_700_000_000_000 to "Řádek\n„s uvozovkami“"), "Zpráva",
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
    fun `garbage is refused`() {
        assertThrows(JSONException::class.java) { decodeSnapshot("{}") }
    }
}
