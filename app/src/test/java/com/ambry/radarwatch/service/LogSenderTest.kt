package com.ambry.radarwatch.service

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogSenderTest {
    @get:Rule val folder = TemporaryFolder()

    private val stored = linkedMapOf<String, String>()
    private var offline = false
    private val own by lazy { folder.newFolder("own") }
    private val dash by lazy { folder.newFolder("dash") }
    private val log by lazy { File(own, "log_20261228.txt") }

    /** A new one each time, as after a restart of the app. */
    private fun send() = LogSender(mapOf("POCO" to own, "dash" to dash), File(folder.root, "sent")) { path, bytes ->
        if (offline) throw IOException("offline")
        stored[path] = String(bytes)
    }.send()

    @Test fun `only what was added is sent`() {
        log.writeText("one\n")
        send()
        send()
        log.appendText("two\n")
        send()
        assertEquals(
            mapOf("POCO/log_20261228/00000000-00000004.txt" to "one\n", "POCO/log_20261228/00000004-00000008.txt" to "two\n"), stored,
        )
    }

    @Test fun `nothing is lost without internet`() {
        log.writeText("one\n")
        offline = true
        assertThrows(IOException::class.java) { send() }
        log.appendText("two\n")
        offline = false
        send()
        assertEquals("one\ntwo\n", stored.values.joinToString(""))
    }

    @Test fun `a long log goes in pieces`() {
        val text = "0123456789".repeat(LogSender.MAX_PIECE / 8)
        log.writeText(text)
        send()
        assertEquals(2, stored.size)
        assertEquals(text, stored.toSortedMap().values.joinToString(""))
    }

    @Test fun `the log of another dash phone starts again`() {
        val received = File(dash, "log_20261228.txt")
        received.writeText("a long log of the first phone\n")
        send()
        received.writeText("second\n")
        send()
        assertEquals("second\n", stored["dash/log_20261228/00000000-00000007.txt"])
    }

    @Test fun `only text that can be a key is taken`() {
        assertTrue(LogUploader.isToken(" github_pat_11ABCDEFG0123456789_abc\n"))
        for (bad in listOf("", "short", "https://github.com/settings/tokens", "github_pat_11ABCDEFG\n0123456789")) assertFalse(LogUploader.isToken(bad))
    }

    @Test fun `nothing but logs is sent`() {
        File(dash, "owner").writeText("secret")
        send()
        assertTrue(stored.isEmpty())
    }
}
