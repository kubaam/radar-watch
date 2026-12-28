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
import java.util.Base64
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

    /** Empty turns the sending off. */
    fun setToken(context: Context, token: String) {
        val file = tokenFile(context)
        if (isToken(token)) file.writeText(token.trim()) else file.delete()
        status.value = null
        nextAt = 0
        run(context)
    }

    /** Cheap to call often. */
    fun run(context: Context) {
        val app = context.applicationContext
        if (SystemClock.elapsedRealtime() < nextAt || !hasToken(app) || !online(app) || !busy.compareAndSet(false, true)) return
        nextAt = SystemClock.elapsedRealtime() + EVERY_MS
        thread(name = "log-upload") {
            val awake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadarWatch:logs")
            awake.acquire(WAKELOCK_MS)
            try {
                val token = tokenFile(app).readText()
                val own = Build.MODEL.replace(Regex("[^A-Za-z0-9]+"), "-")
                val folders = mapOf(own to DebugLog.ownDir(app), "dash" to DebugLog.receivedDir(app))
                LogSender(folders, file(app, "log_sent")) { path, bytes -> put(token, path, bytes) }.send()
                status.value = tr("Záznam je odeslaný.", "The log was sent.")
            } catch (e: IOException) {
                Log.w(TAG, "The debug log was not sent", e)
                nextAt = SystemClock.elapsedRealtime() + RETRY_MS
                status.value = tr("Záznam se nepodařilo odeslat: ${e.message}", "The log could not be sent: ${e.message}")
            } finally {
                busy.set(false)
                if (awake.isHeld) awake.release()
            }
        }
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
                403, 404 -> throw IOException(tr("klíč nemá přístup k repozitáři radar-watch-logs", "the key has no access to the repository radar-watch-logs"))
                else -> throw IOException("HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Sends only what was added to the logs since the last time, each piece as a new file:
 * `<folder>/log_20261228/<first byte>-<end>.txt`. Names sort in the order of the text.
 * [sent] remembers how much of each log is stored.
 */
internal class LogSender(
    private val folders: Map<String, File>,
    private val sent: File,
    private val put: (path: String, bytes: ByteArray) -> Unit,
) {
    fun send() {
        val logs = folders.flatMap { (name, folder) -> DebugLog.files(folder).map { "$name/${it.nameWithoutExtension}" to it } }.toMap()
        // Logs that the phone has deleted are forgotten.
        val done = read().filterKeys { it in logs }.toMutableMap()
        for ((key, file) in logs) {
            // A shorter log than before is a different one: another dash phone was linked.
            var at = (done[key] ?: 0).takeIf { it <= file.length() } ?: 0
            while (true) {
                val bytes = readPart(file, at, MAX_PIECE)
                if (bytes.isEmpty()) break
                val end = at + bytes.size
                put("$key/%08d-%08d.txt".format(Locale.US, at, end), bytes)
                at = end
                done[key] = at
                sent.writeText(done.entries.joinToString("\n") { "${it.key}=${it.value}" })
            }
        }
    }

    private fun read(): Map<String, Long> = if (!sent.exists()) emptyMap() else sent.readLines().mapNotNull { line ->
        line.substringAfterLast('=').toLongOrNull()?.let { line.substringBeforeLast('=') to it }
    }.toMap()

    companion object {
        const val MAX_PIECE = 512 * 1024
    }
}
