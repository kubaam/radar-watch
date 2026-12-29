package com.ambry.radarwatch.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs monitor2.sh in a real shell with pretended interfaces and tools. */
class SecondMonitorTest {
    @get:Rule val folder = TemporaryFolder()
    private val net by lazy { folder.newFolder("net") }
    private val bin by lazy { folder.newFolder("bin") }
    private val calls by lazy { folder.newFile("calls") }
    private val lines = LinkedBlockingQueue<String>()

    private fun plug(name: String, chip: Int) = File(net, "$name/phy80211").run { mkdirs(); resolve("index").writeText("$chip\n") }

    private fun start(iw: String = "", capture: String = "echo '-70dBm SA:48:e3:c3:01:02:03'; echo '-70dBm SA:00:11:22:33:44:55'; exec sleep 30"): Process {
        assumeTrue(File("/bin/sh").exists() && File("/usr/bin/pkill").exists())
        for ((name, body) in listOf("iw" to iw, "ip" to "", "tcpdump" to capture)) {
            File(bin, name).apply { writeText("#!/bin/sh\necho \"$name \$*\" >> '$calls'\n$body\n") }.setExecutable(true)
        }
        val script = File("src/main/res/raw/monitor2.sh").path
        val process = ProcessBuilder("/bin/sh", script, "48:e3:c3").apply {
            environment() += mapOf("PATH" to "$bin:${System.getenv("PATH")}", "NET" to net.path, "PAUSE" to "0.1")
        }.start()
        thread(isDaemon = true) { process.inputStream.bufferedReader().forEachLine(lines::add) }
        return process
    }

    private fun next(): String? = lines.poll(5, TimeUnit.SECONDS)

    private fun Process.end() {
        outputStream.close()
        assertTrue(waitFor(5, TimeUnit.SECONDS))
    }

    @Test
    fun `captures on the second chip and gives it back`() {
        plug("wlan0", 0)
        plug("wlan1", 0)
        plug("wlan2", 1)
        val script = start()
        assertEquals(
            listOf("# Wi-Fi interface wlan0 on chip 0", "# Wi-Fi interface wlan1 on chip 0", "# Wi-Fi interface wlan2 on chip 1", "# capturing on wlan2", "READY", "-70dBm SA:48:e3:c3:01:02:03"),
            List(6) { next() },
        )
        script.end()
        val called = calls.readLines()
        assertTrue("iw dev wlan2 set type managed" in called)
        assertFalse(called.any { "wlan0" in it || "wlan1" in it })
        Thread.sleep(600)
        val after = calls.readLines().size
        Thread.sleep(600)
        assertEquals("nothing keeps running", after, calls.readLines().size)
    }

    @Test
    fun `other interfaces of the built-in chip are left alone until an adapter comes`() {
        plug("wlan0", 0)
        plug("wlan1", 0)
        val script = start()
        repeat(2) { next() }
        Thread.sleep(500)
        assertTrue(lines.isEmpty() && calls.readLines().isEmpty())
        plug("wlan2", 1)
        assertEquals(listOf("# capturing on wlan2", "READY"), List(2) { next() })
        script.end()
    }

    @Test
    fun `an unplugged adapter is lost`() {
        plug("wlan0", 0)
        plug("wlan1", 1)
        val script = start(capture = "sleep 0.3; rm -r '$net/wlan1'")
        assertEquals(listOf("# capturing on wlan1", "READY", "LOST"), List(5) { next() }.drop(2))
        script.end()
    }

    @Test
    fun `an adapter that cannot capture is asked only once`() {
        plug("wlan0", 0)
        plug("wlan1", 1)
        val script = start(iw = "case \"\$*\" in *monitor) exit 1 ;; esac")
        assertEquals("# wlan1 cannot capture", List(3) { next() }.last())
        Thread.sleep(500)
        assertEquals(1, calls.readLines().count { it.endsWith("monitor") })
        script.end()
    }
}
