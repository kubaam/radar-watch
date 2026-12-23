package com.ambry.radarwatch.core

import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupTest {
    private val report = SpeedCamera("user", "1766480000000", CameraKind.REPORTED, 50.0755, 14.4378, travelDeg = 270)
    private val backup = Backup(listOf(report, report.copy(ref = "1766480000001", travelDeg = null)), setOf("osm:1", "mapatlas:x:2"))

    @Test
    fun `what was saved comes back`() {
        assertEquals(backup, Backup.decode(backup.encode()))
        val empty = Backup(emptyList(), emptySet())
        assertEquals(empty, Backup.decode(empty.encode()))
    }

    @Test
    fun `other files are refused`() {
        for (text in listOf("", "[]", "{}", "not json", """{"type":"FeatureCollection","features":[]}""")) {
            assertThrows(text, JSONException::class.java) { Backup.decode(text) }
        }
        assertThrows(JSONException::class.java) { Backup.decode(changed { put("version", 2) }) }
    }

    @Test
    fun `nonsense inside is refused as a whole`() {
        fun report(edit: JSONObject.() -> Unit) = changed { getJSONArray("reports").getJSONObject(0).edit() }
        assertThrows(JSONException::class.java) { Backup.decode(report { put("lat", 90.1) }) }
        assertThrows(JSONException::class.java) { Backup.decode(report { put("lon", -180.1) }) }
        assertThrows(JSONException::class.java) { Backup.decode(report { put("travel", 360) }) }
        assertThrows(JSONException::class.java) { Backup.decode(report { put("ref", "1; DROP") }) }
        assertThrows(JSONException::class.java) { Backup.decode(report { remove("lat") }) }
    }

    private fun changed(edit: JSONObject.() -> Unit): String = JSONObject(backup.encode()).apply(edit).toString()
}
