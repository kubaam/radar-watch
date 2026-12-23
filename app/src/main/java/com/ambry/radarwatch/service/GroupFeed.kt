package com.ambry.radarwatch.service

import android.util.Log
import com.ambry.radarwatch.core.GroupCode
import com.ambry.radarwatch.core.Patrol
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Passes patrols between the phones of one group within a second or so. The public server ntfy.sh keeps the connection
 * open and hands out messages, without an account; everything on it is encrypted by [GroupCode].
 * Callbacks come on background threads.
 */
class GroupFeed(
    private val code: GroupCode,
    private val onPatrol: (Patrol) -> Unit,
    private val onOnline: (Boolean) -> Unit,
    private val onSent: (Boolean) -> Unit,
    private val server: String = "https://ntfy.sh",
) {
    @Volatile private var closed = false
    @Volatile private var connection: HttpURLConnection? = null
    private val hurry = Semaphore(0)
    private val unsent = ConcurrentLinkedQueue<Patrol>()
    private val sender = Executors.newSingleThreadExecutor()

    /** Where to continue after a dropout: nothing that is still believed may be lost. */
    private var since = FIRST_SINCE
    private val listener = thread(name = "group") { run() }

    fun send(patrol: Patrol) = sender.execute {
        val sent = trySend(code.seal(patrol.encode()))
        // A late report would look fresh, but that something is over stays true.
        if (!sent && patrol.gone) unsent += patrol
        if (!closed) onSent(sent)
    }

    private fun sendUnsent() {
        while (!closed) send(unsent.poll() ?: return)
    }

    /** What is being sent is still finished. */
    fun close() {
        closed = true
        sender.shutdown()
        listener.interrupt()
        thread { connection?.disconnect() } // Touches the network, which the main thread must not.
    }

    /** Another network has taken over, so what is open or waiting is of no use. */
    fun reconnect() {
        hurry.release()
        connection?.let { old -> thread { old.disconnect() } }
    }

    private fun run() {
        var failures = 0
        try {
            while (!closed) {
                var waitMs = 1_000L
                var refused = false
                hurry.drainPermits()
                try {
                    listen { failures = 0 }
                } catch (e: Refused) {
                    if (e.status == 400) since = FIRST_SINCE
                    refused = true // The server wants to be left alone, whatever the network does.
                    waitMs = maxOf(e.retryAfterMs, pause(failures++))
                    Log.w(TAG, "Group: ${e.message}")
                } catch (e: IOException) {
                    // The signal may be back any moment, and an unreachable server is not burdened by trying.
                    waitMs = pause(failures++).coerceAtMost(MAX_OFFLINE_WAIT_MS)
                    Log.d(TAG, "Group: ${e.message}")
                }
                if (closed) break
                onOnline(false)
                if (refused) Thread.sleep(waitMs) else if (hurry.tryAcquire(waitMs, TimeUnit.MILLISECONDS)) failures = 0
            }
        } catch (e: InterruptedException) {
            Log.d(TAG, "Group closed")
        }
    }

    private fun pause(failures: Int): Long = (2_000L shl failures.coerceAtMost(7)) + Random.nextLong(2_000)

    private fun listen(onOpen: () -> Unit) {
        val open = open("/json?since=$since")
        connection = open
        try {
            if (closed) return
            // The server sends a sign of life every 45 seconds.
            open.readTimeout = 60_000
            check(open)
            open.inputStream.bufferedReader().use { reader ->
                while (!closed) receive(reader.readLine() ?: return, onOpen)
            }
        } finally {
            connection = null
            open.disconnect()
        }
    }

    private fun receive(line: String, onOpen: () -> Unit) {
        try {
            val json = JSONObject(line)
            when (json.getString("event")) {
                "open" -> {
                    onOpen()
                    onOnline(true)
                    sendUnsent()
                }
                "message" -> {
                    since = json.getString("id")
                    val text = code.open(json.optString("message")) ?: return
                    Patrol.decode(text, json.getLong("time") * 1_000)?.let(onPatrol)
                }
            }
        } catch (e: JSONException) {
            Log.w(TAG, "Unknown message in the group", e)
        }
    }

    private fun trySend(sealed: String): Boolean {
        for (attempt in 0..3) {
            if (attempt > 0) TimeUnit.SECONDS.sleep(attempt * 5L)
            val open = open("")
            try {
                open.doOutput = true
                open.readTimeout = 15_000
                open.outputStream.use { it.write(sealed.toByteArray()) }
                check(open)
                return true
            } catch (e: IOException) {
                Log.i(TAG, "Sending to the group: ${e.message}")
            } finally {
                open.disconnect()
            }
        }
        return false
    }

    private fun open(path: String): HttpURLConnection = (URL("$server/${code.channel}$path").openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        setRequestProperty("User-Agent", "RadarWatch/1.0 (Android)")
        // Android asks for gzip by itself, and unpacking holds a message back until more data comes.
        setRequestProperty("Accept-Encoding", "identity")
    }

    private fun check(open: HttpURLConnection) {
        val status = open.responseCode
        if (status != 200) throw Refused(status, (open.getHeaderField("Retry-After")?.toLongOrNull() ?: 0) * 1_000)
    }

    private class Refused(val status: Int, val retryAfterMs: Long) : IOException("HTTP $status")

    private companion object {
        const val TAG = "RadarWatch"
        const val MAX_OFFLINE_WAIT_MS = 20_000L
        const val FIRST_SINCE = "4h"
    }
}
