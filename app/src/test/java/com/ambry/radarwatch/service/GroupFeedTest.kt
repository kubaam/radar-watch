package com.ambry.radarwatch.service

import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.GroupCode
import com.ambry.radarwatch.core.Patrol
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Talks to a small imitation of ntfy.sh with the message format of the real one. */
class GroupFeedTest {
    private val code = GroupCode.create()
    private val patrol = Patrol(CameraKind.PATROL, 50.0, 14.0, 1_800_000_000_000)
    private val received = LinkedBlockingQueue<Patrol>()
    private val online = LinkedBlockingQueue<Boolean>()
    private val sent = LinkedBlockingQueue<Boolean>()
    private val requests = LinkedBlockingQueue<String>()
    private val posted = LinkedBlockingQueue<String>()

    /** Answers to successive subscriptions; without one the connection stays open and silent. */
    private val answers = LinkedBlockingQueue<(Socket) -> Unit>()
    private val sockets = CopyOnWriteArrayList<Socket>()
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val url = "http://127.0.0.1:${server.localPort}"

    init {
        thread(isDaemon = true) {
            try {
                while (true) {
                    val socket = server.accept()
                    sockets += socket
                    thread(isDaemon = true) { serve(socket) }
                }
            } catch (e: IOException) {
                // The test is over.
            }
        }
    }

    private fun serve(socket: Socket) {
        val reader = socket.getInputStream().bufferedReader()
        val (method, path) = reader.readLine().split(" ")
        val length = generateSequence { reader.readLine().ifEmpty { null } }
            .firstNotNullOfOrNull { line -> line.lowercase().substringAfter("content-length: ", "").toIntOrNull() } ?: 0
        if (method == "POST") {
            while (reader.readLine().isNotEmpty()) Unit
            posted += String(CharArray(length).also { reader.read(it) })
            answer(socket, "200 OK")
            socket.close()
        } else {
            requests += path
            answers.poll()?.invoke(socket) ?: stream(socket, close = false)
        }
    }

    private fun answer(socket: Socket, status: String, vararg headers: String) {
        val head = listOf("HTTP/1.1 $status", "Connection: close") + headers
        socket.getOutputStream().write((head.joinToString("\r\n") + "\r\n\r\n").toByteArray())
    }

    private val feed = GroupFeed(code, received::add, online::add, sent::add, url)

    @After
    fun stop() {
        feed.close()
        server.close()
        sockets.forEach(Socket::close)
    }

    private fun message(id: String, text: String) =
        JSONObject().put("id", id).put("time", 1_800_000_000).put("event", "message").put("message", text).toString()

    private fun stream(socket: Socket, vararg lines: String, close: Boolean) {
        answer(socket, "200 OK")
        for (line in listOf("""{"id":"o","time":1,"event":"open"}""") + lines) socket.getOutputStream().write((line + "\n").toByteArray())
        if (close) socket.close()
    }

    private fun <T> LinkedBlockingQueue<T>.next(): T? = poll(10, TimeUnit.SECONDS)

    @Test
    fun `patrols of the group arrive and continue after a dropout`() {
        assertEquals("/${code.channel}/json?since=1h", requests.next())
        assertTrue(online.next()!!)
        // Only the next connection gets this; the first one is cut by stopping it from the other side.
        val other = GroupCode.create()
        answers += { socket ->
            stream(
                socket, "garbage", message("a", other.seal(patrol.encode())), message("b", "hello"), """{"event":"keepalive"}""",
                message("c", code.seal(patrol.encode())), close = true,
            )
        }
        val second = GroupFeed(code, received::add, online::add, sent::add, url)
        try {
            assertEquals("/${code.channel}/json?since=1h", requests.next())
            assertEquals(patrol, received.next())
            assertNull("strangers must not be heard", received.poll(200, TimeUnit.MILLISECONDS))
            assertTrue(online.next()!!)
            assertFalse(online.next()!!)
            assertEquals("/${code.channel}/json?since=c", requests.next())
            assertTrue(online.next()!!)
        } finally {
            second.close()
        }
    }

    @Test
    fun `a message is sent encrypted`() {
        feed.send(patrol)
        assertTrue(sent.next()!!)
        val text = posted.next()!!
        assertFalse("50.0" in text)
        assertEquals(patrol, Patrol.decode(code.open(text)!!, patrol.atMs))
    }

    @Test
    fun `waits as long as the server asks`() {
        requests.next()
        assertTrue(online.next()!!) // The first connection is served, so it cannot take the answer below.
        answers += { socket ->
            answer(socket, "429 Too Many Requests", "Retry-After: 4")
            socket.close()
        }
        val second = GroupFeed(code, received::add, online::add, sent::add, url)
        try {
            requests.next()
            val refused = System.nanoTime()
            requests.next()
            assertTrue(System.nanoTime() - refused >= 3_900_000_000)
        } finally {
            second.close()
        }
    }

    @Test
    fun `a closed feed stays silent`() {
        requests.next()
        assertTrue(online.next()!!)
        feed.close()
        assertNull(online.poll(1_500, TimeUnit.MILLISECONDS))
        assertNull(requests.poll())
    }
}
