package com.ambry.radarwatch.service

import com.ambry.radarwatch.core.SweepPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs the root scanner in a real shell with pretended iw and cmd. */
class WifiScannerTest {
    @get:Rule val folder = TemporaryFolder()

    /** Returns what the scanner printed and which commands it called. */
    private fun scan(iw: String, vararg requests: String): Pair<List<String>, List<String>> {
        assumeTrue(File("/bin/sh").exists())
        val calls = File(folder.root, "calls")
        for ((name, body) in listOf("iw" to iw, "cmd" to "")) {
            File(folder.root, name).apply { writeText("#!/bin/sh\necho \"$name \$*\" >> '$calls'\n$body\n") }.setExecutable(true)
        }
        val shell = ProcessBuilder("/bin/sh", "-c", RootOps.WIFI_SCANNER)
            .apply { environment()["PATH"] = "${folder.root}:${System.getenv("PATH")}" }.start()
        shell.outputStream.use { out -> requests.forEach { out.write("$it\n".toByteArray()) } }
        val printed = shell.inputStream.bufferedReader().readLines()
        assertTrue(shell.waitFor(10, TimeUnit.SECONDS))
        return printed to calls.readLines().filter { "info" !in it }
    }

    private val works = "case \"\$*\" in *scan*) printf 'BSS 48:e3:c3:01:02:03(on wlan0)\\n\\tfreq: 2412\\n\\tsignal: -87.00 dBm\\n\\tSSID: x\\n' ;; esac"

    @Test
    fun `on a hotspot only the given channels are scanned`() {
        val (printed, calls) = scan(works, SweepPlan.connected(0).joinToString(" "))
        assertEquals(listOf("iw dev wlan0 scan freq 2412 2437 2462 2417 2422 2427 flush"), calls)
        assertEquals(listOf("BSS 48:e3:c3:01:02:03(on wlan0)", "\tsignal: -87.00 dBm", "\tSSID: x"), printed)
    }

    @Test
    fun `off a network full scans and quick sweeps take turns`() {
        assertEquals(listOf("cmd wifi start-scan", "iw dev wlan0 scan freq 2412 2437 2462 flush"), scan(works, "full", "near").second)
    }

    @Test
    fun `a chip without 5 GHz still scans the farthest channels`() {
        val (printed, calls) = scan("case \"\$*\" in *5180*) exit 1 ;; esac\n$works", "2412 2437 2462 5180")
        assertEquals("iw dev wlan0 scan freq 2412 2437 2462 flush", calls.last())
        assertEquals(3, printed.size)
    }

    @Test
    fun `every other sweep only listens`() {
        assertEquals(
            listOf("iw dev wlan0 scan freq 2412 2437 2462 flush passive", "iw dev wlan0 scan freq 2412 5180 flush passive", "iw dev wlan0 scan freq 2412 2437 2462 flush"),
            scan(works, "near passive", "2412 5180 passive", "near").second,
        )
    }

    @Test
    fun `without iw ordinary scans come less often on a hotspot`() {
        assertEquals(listOf("cmd wifi start-scan"), scan("exit 1", *Array(5) { "2412 2437" }).second)
        folder.root.resolve("calls").delete()
        assertEquals(listOf("cmd wifi start-scan"), scan("exit 1", "near", "near", "near").second)
    }

    @Test
    fun `sweeps on a hotspot cover every channel and always the farthest ones`() {
        val sweeps = (0 until SweepPlan.ROUND).map(SweepPlan::connected)
        assertTrue(sweeps.all { it.containsAll(SweepPlan.FARTHEST) && it.size <= 7 })
        val twoFour = (1..13).map { 2407 + 5 * it }
        val five = ((36..64 step 4) + (100..140 step 4) + (149..165 step 4)).map { 5000 + 5 * it }
        assertEquals((twoFour + five).toSet(), sweeps.flatten().toSet())
    }
}
