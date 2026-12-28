package com.ambry.radarwatch.service

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileTransferTest {
    @get:Rule val folder = TemporaryFolder()

    private val clip = "RadarWatch_20261228_180000.mp4"
    private val log = "log_20261228.txt"
    private val dash = mutableMapOf(clip to ByteArray(1_000) { it.toByte() }, log to "one\n".toByteArray())
    private val done = mutableMapOf<String, ByteArray>()
    private var wanted = true
    private val logs by lazy { File(folder.root, "logs") }

    private fun receiver() = FileReceiver(
        File(folder.root, "incoming"), logs, { wanted }, { it in done }, { true },
    ) { file -> done[file.name] = file.readBytes(); file.delete() }

    private fun offers() = encodeOffers(dash.map { Offer(it.key, it.value.size.toLong()) }).substring(FILE_LINE.length)

    private fun part(ask: FileReceiver.Ask, max: Int = 300): String {
        val all = dash[ask.name] ?: ByteArray(0)
        val at = ask.at.toInt()
        return encodePart(ask.name, ask.at, all.copyOfRange(at, minOf(all.size, at + max))).substring(FILE_LINE.length)
    }

    private fun download(receiver: FileReceiver) {
        var ask = receiver.onLine(offers())
        while (ask != null) ask = receiver.onLine(part(ask))
    }

    @Test
    fun `downloads the log first and the whole clip once`() {
        val receiver = receiver()
        assertEquals(FileReceiver.Ask(log, 0), receiver.onLine(offers()))
        download(receiver)
        assertArrayEquals(dash[clip], done[clip])
        assertEquals("one\n", File(logs, log).readText())
        assertNull(receiver.onLine(offers()))
        assertNull(receiver.progress)
    }

    @Test
    fun `continues where the lost link ended`() {
        dash.remove(log)
        val first = receiver()
        first.onLine(part(first.onLine(offers())!!))
        val second = receiver()
        assertEquals(FileReceiver.Ask(clip, 300), second.onLine(offers()))
        assertEquals(clip to 30, second.progress)
        download(second)
        assertArrayEquals(dash[clip], done[clip])
    }

    @Test
    fun `a growing log brings only its new end`() {
        val receiver = receiver()
        download(receiver)
        dash[log] = "one\ntwo\n".toByteArray()
        assertEquals(FileReceiver.Ask(log, 4), receiver.onLine(offers()))
        download(receiver)
        assertEquals("one\ntwo\n", File(logs, log).readText())
    }

    @Test
    fun `a clip deleted meanwhile does not stop the others`() {
        val receiver = receiver()
        val offers = offers()
        dash.remove(clip)
        var ask = receiver.onLine(offers)
        var steps = 0
        while (ask != null && steps++ < 10) ask = receiver.onLine(part(ask))
        assertNull(ask)
        assertTrue(done.isEmpty())
    }

    @Test
    fun `a locked dash phone does not make the piece downloaded so far disappear`() {
        dash.remove(log)
        val receiver = receiver()
        receiver.onLine(part(receiver.onLine(offers())!!))
        assertNull(receiver.onLine(encodeOffers(emptyList(), complete = false).substring(FILE_LINE.length)))
        assertEquals(FileReceiver.Ask(clip, 300), receiver.onLine(offers()))
    }

    @Test
    fun `clips can be refused and logs still come`() {
        wanted = false
        download(receiver())
        assertTrue(done.isEmpty())
        assertTrue(File(logs, log).exists())
    }

    @Test
    fun `a name cannot lead out of the folder`() {
        for (name in listOf("../RadarWatch_1.mp4", "RadarWatch_1.mp4/../x", "RadarWatch_/x.mp4", "RadarWatch_1.apk", "../log_20261228.txt")) {
            assertFalse(name, isClip(name) || DebugLog.isLog(name))
        }
        assertTrue(isClip("RadarWatch_20261228_180000 (1).mp4"))
    }
}
