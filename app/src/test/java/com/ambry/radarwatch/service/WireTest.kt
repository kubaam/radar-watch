package com.ambry.radarwatch.service

import com.ambry.radarwatch.core.LinkCode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WireTest {
    private val home = InetAddress.getLoopbackAddress()
    private val code = LinkCode.create()
    private val server = WifiServer(code, port = 0)
    private val pool = Executors.newCachedThreadPool()

    @After
    fun stop() {
        server.close()
        pool.shutdownNow()
    }

    private fun call(code: LinkCode, gateway: InetAddress? = home) = callOverWifi(code, gateway, home, server.port)

    @Test
    fun `two phones with the same code talk both ways`() {
        val accepted = pool.submit<WifiWire> { server.accept() }
        val dash = call(LinkCode.parse(code.text.lowercase().replace("-", " "))!!)
        val control = accepted.get(10, TimeUnit.SECONDS)
        val long = "ž".repeat(100_000)
        dash.send(long)
        dash.send("")
        control.send("{\"name\":\"radio\"}")
        assertEquals(long, control.receive())
        assertEquals("", control.receive())
        assertEquals("{\"name\":\"radio\"}", dash.receive())
        dash.close()
        assertNull(control.receive())
        control.close()
    }

    @Test
    fun `the phone is found when it is not the gateway`() {
        val accepted = pool.submit<WifiWire> { server.accept() }
        call(code, gateway = null).close()
        accepted.get(10, TimeUnit.SECONDS).close()
        assertThrows(IOException::class.java) { call(LinkCode.create(), gateway = null) }
    }

    @Test
    fun `strangers are refused and the right phone still gets through`() {
        val accepted = pool.submit<WifiWire> { server.accept() }
        assertThrows(IOException::class.java) { call(LinkCode.create()) }
        Socket(home, server.port).use { it.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray()) }
        Socket(home, server.port).use { it.getOutputStream().write(ByteArray(5_000) { 'A'.code.toByte() }) }
        call(code).close()
        accepted.get(10, TimeUnit.SECONDS).close()
    }

    @Test
    fun `slow strangers do not keep the right phone waiting`() {
        val strangers = List(3) { Socket(home, server.port) }
        val nonce = "A".repeat(22) + "==\n"
        strangers.forEach { it.getOutputStream().write(nonce.toByteArray()) }
        val trickle = pool.submit {
            try {
                while (true) {
                    strangers.forEach { it.getOutputStream().write('A'.code) }
                    Thread.sleep(500)
                }
            } catch (e: IOException) { // Hung up on.
            }
        }
        // They all share one address here and use up its calls, so the phone gets through as soon as they are cut off.
        val started = System.nanoTime()
        val accepted = pool.submit<WifiWire> { server.accept() }
        while (!accepted.isDone) try {
            call(code).close()
        } catch (e: IOException) {
            Thread.sleep(200)
        }
        accepted.get().close()
        assertTrue(System.nanoTime() - started < 8_000_000_000)
        trickle.cancel(true)
        strangers.forEach(Socket::close)
    }

    @Test
    fun `closing the server ends the waiting`() {
        val accepted = pool.submit<WifiWire> { server.accept() }
        Thread.sleep(200)
        server.close()
        assertThrows(ExecutionException::class.java) { accepted.get(5, TimeUnit.SECONDS) }
    }

    @Test
    fun `lines cannot be repeated, reordered or sent back`() {
        val a = ByteArray(16) { 1 }
        val b = ByteArray(16) { 2 }
        fun server() = code.session(a, b, true)
        fun client() = code.session(a, b, false)
        val from = client()
        val lines = listOf(from.seal("one"), from.seal("two"))
        assertEquals("one", server().open(lines[0]))
        assertThrows(GeneralSecurityException::class.java) { server().open(lines[1]) }
        val twice = server()
        twice.open(lines[0])
        assertThrows(GeneralSecurityException::class.java) { twice.open(lines[0]) }
        assertThrows(GeneralSecurityException::class.java) { client().open(lines[0]) }
        assertThrows(GeneralSecurityException::class.java) { code.session(a, a, true).open(lines[0]) }
    }

    @Test
    fun `a code is easy to copy and is not a Bluetooth address`() {
        assertTrue(Regex("[A-HJ-NP-Z2-9]{5}-[A-HJ-NP-Z2-9]{5}").matches(code.text))
        assertNotEquals(LinkCode.create().text, code.text)
        for (other in listOf("", "02:00:00:00:00:01", "ABCDE-FGHJ", "ABCDE-FGHJ0", "ABCDE-FGHJKL")) assertNull(other, LinkCode.parse(other))
    }

    @Test
    fun `the beacon changes every hour and only the right phone knows it`() {
        val same = LinkCode.parse(code.text)!!
        assertTrue(code.beacon(5).contentEquals(same.beacon(5)))
        assertEquals(8, code.beacon(5).size)
        assertTrue(!code.beacon(5).contentEquals(code.beacon(6)) && !code.beacon(5).contentEquals(LinkCode.create().beacon(5)))
    }
}
