package com.ambry.radarwatch.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.ambry.radarwatch.core.tr
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/**
 * Sends the debug logs to a private GitHub repository, but only from a phone where the user has pasted a key to it.
 * The key must never be in the app: its APK is public and the logs tell where the car was and what was around.
 */
object LogUploader {
    private const val TAG = "RadarWatch"
    private const val CONTENTS = "https://api.github.com/repos/kubaam/radar-watch-logs/contents/"
    private val TOKEN = Regex("[A-Za-z0-9_]{20,255}")
    private const val EVERY_MS = 5 * 60_000L
    private const val RETRY_MS = 30 * 60_000L
    private const val WAKELOCK_MS = 5 * 60_000L

    /** The result of the last attempt for the settings, null before the first one. */
    val status = MutableStateFlow<String?>(null)

    private val busy = AtomicBoolean()
    @Volatile private var nextAt = 0L

    // Android backs up the settings to Google, so the key and what was sent stay outside them.
    private fun file(context: Context, name: String) = File(context.createDeviceProtectedStorageContext().noBackupFilesDir, name)
    private fun tokenFile(context: Context) = file(context, "log_token")

    fun hasToken(context: Context): Boolean = tokenFile(context).length() > 0

    /** GitHub keys have only these characters. Anything else could not even be put in the request. */
    fun isToken(text: String): Boolean = TOKEN.matches(text.trim())

    /** Empty turns the sending off, also in the middle of an upload. */
    fun setToken(context: Context, token: String) {
        val file = tokenFile(context)
        status.value = null
        try {
            if (isToken(token)) file.writeText(token.trim()) else file.delete()
        } catch (e: IOException) {
            file.delete()
            status.value = tr("Klíč se nepodařilo uložit: ${e.message}", "The key could not be saved: ${e.message}")
            return
        }
        if (!hasToken(context)) return
        // There is always something to send then, so a wrong key shows at once.
        DebugLog.open(context)
        DebugLog.add("Sending of the log turned on")
        run(context, force = true)
    }

    /** Cheap to call often. [force] does not wait until the next attempt is due. */
    fun run(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        if (force) nextAt = 0
        if (SystemClock.elapsedRealtime() < nextAt || !hasToken(app) || !online(app) || !busy.compareAndSet(false, true)) return
        nextAt = SystemClock.elapsedRealtime() + EVERY_MS
        thread(name = "log-upload") {
            val awake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadarWatch:logs")
            awake.acquire(WAKELOCK_MS)
            var token = ""
            try {
                token = tokenFile(app).readText()
                DebugLog.flush()
                val own = Build.MODEL.replace(Regex("[^A-Za-z0-9]+"), "-")
                val folders = mapOf(own to DebugLog.ownDir(app), "dash" to DebugLog.receivedDir(app))
                val names = LogSender(folders, file(app, "log_sent")) { path, bytes ->
                    if (!isCurrent(app, token)) throw IOException("The key was changed")
                    put(token, path, bytes)
                }.send()
                val time = SimpleDateFormat("d. M. HH:mm", Locale.US).format(Date())
                if (names.isNotEmpty() && isCurrent(app, token)) status.value = tr("Naposledy odesláno $time: ${names.joinToString()}", "Last sent $time: ${names.joinToString()}")
            } catch (e: IOException) {
                Log.w(TAG, "The debug log was not sent", e)
                if (isCurrent(app, token)) {
                    nextAt = SystemClock.elapsedRealtime() + RETRY_MS
                    status.value = tr("Záznam se nepodařilo odeslat: ${e.message}", "The log could not be sent: ${e.message}")
                }
            } finally {
                busy.set(false)
                if (awake.isHeld) awake.release()
            }
            // The user has entered another key meanwhile.
            if (!isCurrent(app, token)) run(app, force = true)
        }
    }

    private fun isCurrent(app: Context, token: String): Boolean = try {
        tokenFile(app).readText() == token
    } catch (_: IOException) {
        false
    }

    private fun online(app: Context): Boolean {
        val network = app.getSystemService(ConnectivityManager::class.java).let { it.getNetworkCapabilities(it.activeNetwork) } ?: return false
        return network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun put(token: String, path: String, bytes: ByteArray) {
        val connection = URL(CONTENTS + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "PUT"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.doOutput = true
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "RadarWatch (Android)")
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("Authorization", "Bearer $token")
            val body = JSONObject().put("message", path).put("content", Base64.getEncoder().encodeToString(bytes))
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            when (val code = connection.responseCode) {
                201 -> Unit
                // The file is there already: it was stored, only the answer got lost.
                422 -> Unit
                401 -> throw IOException(tr("GitHub klíč neplatí", "GitHub does not accept the key"))
                403, 404 -> throw IOException(tr("klíč nemá přístup k repozitáři radar-watch-logs ($code)", "the key has no access to the repository radar-watch-logs ($code)"))
                else -> throw IOException("HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Sends only what was added to the logs since the last time, each piece as a new file:
 * `<folder>/log_20261228-<id>/<first byte>-<end>.txt`. Names sort in the order of the text.
 * [sent] remembers how much of each log is stored and where the piece on its way ends.
 */
internal class LogSender(
    private val folders: Map<String, File>,
    private val sent: File,
    private val put: (path: String, bytes: ByteArray) -> Unit,
) {
    private class Progress(val at: Long, val end: Long)

    /** Returns the folders from which something was sent. */
    fun send(): Set<String> {
        val names = mutableSetOf<String>()
        val logs = folders.flatMap { (name, folder) -> DebugLog.files(folder).mapNotNull { file -> idOf(file)?.let { Triple(name, "$name/${file.nameWithoutExtension}-$it", file) } } }
        // Logs that the phone has deleted are forgotten.
        val done = read().filterKeys { key -> logs.any { it.second == key } }.toMutableMap()
        for ((name, key, file) in logs) {
            while (true) {
                val last = done[key] ?: Progress(0, 0)
                // A piece whose answer got lost goes again with the same name, so that nothing is stored twice.
                val max = if (last.end > last.at) (last.end - last.at).toInt() else MAX_PIECE
                val bytes = readPart(file, last.at, max)
                if (bytes.isEmpty()) break
                val end = last.at + bytes.size
                done[key] = Progress(last.at, end)
                write(done)
                put("$key/%08d-%08d.txt".format(Locale.US, last.at, end), bytes)
                done[key] = Progress(end, end)
                write(done)
                names += name
            }
        }
        return names
    }

    /** Tells apart logs of the same day from different phones by their first line. Null until it is complete. */
    private fun idOf(file: File): String? {
        val start = readPart(file, 0, ID_BYTES)
        val end = start.indexOf('\n'.code.toByte())
        if (end < 0 && start.size < ID_BYTES) return null
        val line = if (end < 0) start else start.copyOf(end)
        return MessageDigest.getInstance("SHA-256").digest(line).take(4).joinToString("") { "%02x".format(it) }
    }

    private fun write(done: Map<String, Progress>) = sent.writeText(done.entries.joinToString("\n") { "${it.key}=${it.value.at}=${it.value.end}" })

    private fun read(): Map<String, Progress> = if (!sent.exists()) emptyMap() else sent.readLines().mapNotNull { line ->
        val parts = line.split('=')
        val at = parts.getOrNull(1)?.toLongOrNull()
        val end = parts.getOrNull(2)?.toLongOrNull()
        if (at == null || end == null) null else parts[0] to Progress(at, end)
    }.toMap()

    companion object {
        const val MAX_PIECE = 512 * 1024
        private const val ID_BYTES = 512
    }
}
