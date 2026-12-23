package com.ambry.radarwatch.service

import android.bluetooth.BluetoothSocket
import android.util.Log
import com.ambry.radarwatch.core.LinkCode
import com.ambry.radarwatch.core.LinkSession
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

private const val TAG = "RadarWatch"

/** An open connection between the two linked phones that carries lines of text. */
interface Wire : Closeable {
    /** An empty line only proves that the phone is still there. */
    fun send(line: String)

    /** Null at the end. */
    fun receive(): String?
}

/** Android encrypts it with the key from pairing and notices by itself when the other phone is gone. */
class BluetoothWire(private val socket: BluetoothSocket) : Wire {
    private val reader = socket.inputStream.bufferedReader()
    private val writer = socket.outputStream.bufferedWriter()

    override fun send(line: String) {
        if (line.isEmpty()) return // Versions up to 1.4.1 would not understand it.
        writer.write(line)
        writer.newLine()
        writer.flush()
    }

    override fun receive(): String? = reader.readLine()

    override fun close() = socket.close()
}

/** A connection over Wi-Fi, where anybody may call: only a phone with the same [LinkCode] gets through [open]. */
class WifiWire private constructor(private val socket: Socket, private val input: InputStream, private val session: LinkSession) : Wire {
    override fun send(line: String) = socket.writeLine(session.seal(line))

    override fun receive(): String? = receive(MAX_LINE) {}

    private fun receive(max: Int, beforeByte: () -> Unit): String? = input.readLine(max, beforeByte)?.let(::open)

    private fun open(sealed: String): String = try {
        session.open(sealed)
    } catch (e: GeneralSecurityException) {
        throw IOException("The other phone has another code", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("The other phone sent something unknown", e)
    }

    override fun close() = socket.close()

    companion object {
        private const val MAX_LINE = 1_000_000
        private const val HANDSHAKE_MS = 5_000

        /** Three times [LinkService.HEARTBEAT_MS] and a bit: a phone that has left with its hotspot says no goodbye. */
        private const val SILENCE_MS = 16_000

        /** Closes [socket] when the other side does not know the code. */
        fun open(socket: Socket, code: LinkCode, server: Boolean): WifiWire {
            var done = false
            try {
                socket.tcpNoDelay = true
                // Counts for the whole handshake: a stranger who sends a byte now and then must not hold the line.
                val deadline = System.nanoTime() + HANDSHAKE_MS * 1_000_000L
                val hurry = {
                    val left = (deadline - System.nanoTime()) / 1_000_000
                    if (left <= 0) throw IOException("Too slow")
                    socket.soTimeout = left.toInt()
                }
                val input = socket.getInputStream().buffered()
                val own = ByteArray(16).also(SecureRandom()::nextBytes)
                socket.writeLine(Base64.getEncoder().encodeToString(own))
                val other = try {
                    Base64.getDecoder().decode(input.readLine(100, hurry) ?: throw IOException("Hung up"))
                } catch (e: IllegalArgumentException) {
                    throw IOException("Not a Radar Watch", e)
                }
                val session = if (server) code.session(own, other, true) else code.session(other, own, false)
                val wire = WifiWire(socket, input, session)
                wire.send("")
                if (wire.receive(100, hurry) != "") throw IOException("Not a Radar Watch")
                socket.soTimeout = SILENCE_MS
                done = true
                return wire
            } finally {
                if (!done) socket.close()
            }
        }

        private fun Socket.writeLine(line: String) = getOutputStream().run {
            write((line + "\n").toByteArray())
            flush()
        }

        /** Unlike the usual reader it cannot be made to fill the memory by a stranger. */
        private fun InputStream.readLine(max: Int, beforeByte: () -> Unit): String? {
            val line = java.io.ByteArrayOutputStream()
            while (true) {
                beforeByte()
                val byte = read()
                if (byte < 0) return null
                if (byte == '\n'.code) return line.toString("UTF-8")
                if (line.size() >= max) throw IOException("The line is too long")
                line.write(byte)
            }
        }
    }
}

/** Waits for the dash phone on every local network of this phone, above all on its own hotspot. */
class WifiServer(private val code: LinkCode, port: Int = PORT) : Closeable {
    private val calls = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(port))
    }
    val port: Int = calls.localPort

    /** Answers a phone that asks the whole network who has the same code. */
    private val questions = DatagramSocket(null).apply {
        reuseAddress = true
        bind(InetSocketAddress(calls.localPort))
    }
    private val answering = thread(name = "link-find") {
        val packet = DatagramPacket(ByteArray(200), 200)
        try {
            while (true) {
                packet.length = 200
                questions.receive(packet)
                if (packet.text() == code.tag) try {
                    questions.send(DatagramPacket(ANSWER, ANSWER.size, packet.socketAddress))
                } catch (e: IOException) { // That network has just gone, others may come.
                    Log.d(TAG, "Link: ${e.message}")
                }
            }
        } catch (e: IOException) {
            Log.d(TAG, "Link: ${e.message}")
        }
    }

    /** Phones that know the code. An empty place in the queue means that the server was closed. */
    private val ready = LinkedBlockingQueue<Optional<WifiWire>>()
    private val calling = ConcurrentHashMap<InetAddress, Int>()
    @Volatile private var closed = false

    /** Every caller gets a thread, so that strangers cannot keep the right phone waiting. */
    private val answeringCalls = thread(name = "link-calls") {
        try {
            while (true) {
                val socket = calls.accept()
                val from = socket.inetAddress
                // The mobile network must not even try, and one phone has no reason to call many times at once.
                if (!from.isLocal() || calling.size > MAX_CALLERS || (calling[from] ?: 0) >= MAX_CALLS_EACH) {
                    socket.close()
                    continue
                }
                calling.merge(from, 1, Int::plus)
                thread(name = "link-call") {
                    try {
                        ready += Optional.of(WifiWire.open(socket, code, server = true))
                        if (closed) hangUp()
                    } catch (e: IOException) {
                        Log.w(TAG, "Refused a link: ${e.message}")
                    } finally {
                        calling.computeIfPresent(from) { _, count -> if (count > 1) count - 1 else null }
                    }
                }
            }
        } catch (e: IOException) {
            Log.d(TAG, "Link: ${e.message}")
        }
    }

    /** Blocks until a phone with the right code calls. */
    fun accept(): WifiWire = ready.take().orElseThrow { IOException("Closed") }

    /** Phones already accepted stay connected. */
    override fun close() {
        closed = true
        calls.close()
        questions.close()
        hangUp()
        ready += Optional.empty<WifiWire>()
    }

    private fun hangUp() {
        while (true) ready.poll()?.ifPresent(WifiWire::close) ?: return
    }

    companion object {
        const val PORT = 47_823
        private const val MAX_CALLERS = 20
        private const val MAX_CALLS_EACH = 3
        internal val ANSWER = "radar-watch here".toByteArray()

        private fun InetAddress.isLocal() = isSiteLocalAddress || isLinkLocalAddress || isLoopbackAddress
    }
}

/**
 * Calls the phone with the same [code]: first at [gateway], which is the phone itself when it runs the hotspot, then
 * whoever answers on the network. [connect] and [prepare] tie the sockets to that network.
 */
fun callOverWifi(
    code: LinkCode, gateway: InetAddress?, broadcast: InetAddress, port: Int = WifiServer.PORT,
    prepare: (DatagramSocket) -> Unit = {}, connect: () -> Socket = ::Socket,
): WifiWire {
    fun call(address: InetAddress): WifiWire {
        val socket = connect()
        try {
            socket.connect(InetSocketAddress(address, port), CONNECT_MS)
        } catch (e: IOException) {
            socket.close()
            throw e
        }
        return WifiWire.open(socket, code, server = false)
    }
    if (gateway != null) try {
        return call(gateway)
    } catch (e: IOException) {
        Log.d(TAG, "Link: the gateway is not the other phone: ${e.message}")
    }
    return call(find(code, broadcast, port, prepare))
}

private fun find(code: LinkCode, broadcast: InetAddress, port: Int, prepare: (DatagramSocket) -> Unit): InetAddress =
    DatagramSocket().use { socket ->
        prepare(socket)
        socket.broadcast = true
        socket.soTimeout = FIND_MS
        val question = code.tag.toByteArray()
        socket.send(DatagramPacket(question, question.size, broadcast, port))
        val answer = DatagramPacket(ByteArray(200), 200)
        try {
            socket.receive(answer)
        } catch (e: SocketTimeoutException) {
            throw IOException("The other phone is not on this network", e)
        }
        answer.address
    }

private fun DatagramPacket.text() = String(data, offset, length)

private const val CONNECT_MS = 2_000
private const val FIND_MS = 1_500
