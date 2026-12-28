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
    private var answerLost = false
    private val own by lazy { folder.newFolder("own") }
    private val dash by lazy { folder.newFolder("dash") }
    private val log by lazy { File(own, "log_20261228.txt") }

    /** A new one each time, as after a restart of the app. GitHub refuses to overwrite a file, which counts as stored. */
    private fun send() = LogSender(mapOf("POCO" to own, "dash" to dash), File(folder.root, "sent")) { path, bytes ->
        if (offline) throw IOException("offline")
        stored.putIfAbsent(path, String(bytes))
        if (answerLost) throw IOException("timeout")
    }.send()

    /** The text of each log as it can be put together from the pieces. */
    private fun texts() = stored.toSortedMap().entries.groupBy({ it.key.substringBeforeLast('/') }, { it.value }).values.map { it.joinToString("") }

    @Test fun `only what was added is sent`() {
        log.writeText("one\n")
        assertEquals(setOf("POCO"), send())
        assertEquals(emptySet<String>(), send())
        log.appendText("two\n")
        send()
        assertEquals(listOf("one\n", "two\n"), stored.values.toList())
        assertTrue(stored.keys.all { it.matches(Regex("POCO/log_20261228-[0-9a-f]{8}/\\d{8}-\\d{8}\\.txt")) })
    }

    @Test fun `nothing is lost without internet`() {
        log.writeText("one\n")
        offline = true
        assertThrows(IOException::class.java) { send() }
        log.appendText("two\n")
        offline = false
        send()
        assertEquals(listOf("one\ntwo\n"), texts())
    }

    @Test fun `nothing is stored twice when the answer gets lost`() {
        log.writeText("one\n")
        answerLost = true
        assertThrows(IOException::class.java) { send() }
        log.appendText("two\n")
        answerLost = false
        send()
        assertEquals(listOf("one\ntwo\n"), texts())
    }

    @Test fun `a long log goes in pieces`() {
        val text = "0123456789".repeat(LogSender.MAX_PIECE / 8)
        log.writeText(text)
        send()
        assertEquals(2, stored.size)
        assertEquals(listOf(text), texts())
    }

    @Test fun `the log of another dash phone is a different one, also when it is longer`() {
        val received = File(dash, "log_20261228.txt")
        val first = "first\n" + "a".repeat(LogSender.MAX_PIECE) + "\n"
        val second = "second\n" + "b".repeat(LogSender.MAX_PIECE + 100) + "\n"
        received.writeText(first)
        send()
        received.writeText(second)
        send()
        assertEquals(setOf(first, second), texts().toSet())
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
