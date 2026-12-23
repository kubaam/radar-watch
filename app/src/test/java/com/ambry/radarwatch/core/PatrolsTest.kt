package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PatrolsTest {
    private val now = 1_800_000_000_000
    private val patrol = Patrol(CameraKind.PATROL, 50.0, 14.0, now)

    @Test
    fun `a message survives the trip and only the group can read it`() {
        val code = GroupCode.create()
        val sealed = code.seal(patrol.encode())
        assertEquals(patrol, Patrol.decode(GroupCode.parse(code.text)!!.open(sealed)!!, now))
        assertNull(GroupCode.create().open(sealed))
        assertNull(code.open(sealed.dropLast(2) + if (sealed.endsWith("AA")) "BB" else "AA"))
        for (junk in listOf("", "hello", "áčř", "AAAA")) assertNull(code.open(junk))
        assertNotEquals("the same text never looks the same", sealed, code.seal(patrol.encode()))
        assertFalse(code.text.drop(3) in code.channel)
        assertTrue(Regex("[a-z0-9]{1,64}").matches(code.channel))
    }

    @Test
    fun `the code is found in a pasted message`() {
        val code = GroupCode.create()
        assertEquals(code.text, GroupCode.parse("Přidej se:\n${code.text}\nRadar Watch")!!.text)
        for (junk in listOf("", "RW-", "RW-short", code.text + "x")) assertNull(junk, GroupCode.parse(junk))
    }

    @Test
    fun `nonsense from a member is ignored`() {
        for (text in listOf("", "{}", "[]", """{"kind":"PATROL","lat":91,"lon":0}""", """{"kind":"PATROL","lat":"x","lon":0}""")) {
            assertNull(text, Patrol.decode(text, now))
        }
        assertEquals(CameraKind.PATROL, Patrol.decode("""{"kind":"DRONE","lat":1,"lon":1}""", now)!!.kind)
    }

    @Test
    fun `patrols expire, are confirmed and leave`() {
        val board = PatrolBoard()
        assertTrue(board.add(patrol, now))
        // The echo of an own report, or another driver at almost the same place.
        val later = now + 30 * 60_000
        assertFalse(board.add(patrol.copy(lat = 50.0005, atMs = later), later))
        assertEquals(listOf(patrol.toCamera()), board.cameras(now + PatrolBoard.LIFE_MS + 1))
        assertTrue(board.cameras(later + PatrolBoard.LIFE_MS + 1).isEmpty())
        assertFalse("too old", board.add(patrol, later + PatrolBoard.LIFE_MS + 1))

        board.add(patrol, now)
        board.add(patrol.copy(atMs = now - 1, gone = true), now)
        assertEquals("the news is older than the patrol", 1, board.cameras(now).size)
        board.add(patrol.copy(atMs = now + 1, gone = true), now + 1)
        assertTrue(board.cameras(now + 1).isEmpty())
    }

    @Test
    fun `a flood cannot fill the memory`() {
        val board = PatrolBoard()
        repeat(1_000) { board.add(patrol.copy(lat = it / 100.0 - 5, atMs = now + it), now + it) }
        assertEquals(200, board.cameras(now + 1_000).size)
    }

    @Test
    fun `the driver is warned about a patrol from both directions`() {
        for (heading in listOf(0.0, 180.0)) {
            val start = if (heading == 0.0) 49.99 else 50.01
            val fix = Fix(start, 14.0, 25.0, heading, 1_000)
            assertEquals(1, AlertEngine().ahead(fix, listOf(patrol.toCamera())).size)
        }
    }
}
