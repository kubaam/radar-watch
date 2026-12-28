package com.ambry.radarwatch.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.ambry.radarwatch.BuildConfig
import com.ambry.radarwatch.R
import com.ambry.radarwatch.core.Release
import com.ambry.radarwatch.core.isNewer
import com.ambry.radarwatch.core.parseRelease
import com.ambry.radarwatch.core.tr
import com.ambry.radarwatch.data.CameraDb
import com.ambry.radarwatch.data.Settings
import com.ambry.radarwatch.ui.MainActivity
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONException

/** What the screen shows about updates of the app in this phone. */
data class UpdateState(
    /** Version that is downloaded and verified. */
    val ready: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

/** Only the full APK may read notifications and the screen of navigation apps. */
const val READS_OTHER_APPS = BuildConfig.FLAVOR == "full"

/**
 * Keeps the app up to date from GitHub releases. Android accepts an update only when it is signed with the
 * same key, and then settings, reports and the link to the other phone all stay.
 */
object AppUpdater {
    private const val TAG = "RadarWatch"
    private const val LATEST = "https://api.github.com/repos/kubaam/radar-watch/releases/latest"
    private const val CHECK_MS = 12 * 3_600_000L
    private const val RETRY_MS = 30 * 60_000L
    private const val INSTALL_RETRY_MS = 12 * 3_600_000L
    private const val WAKELOCK_MS = 10 * 60_000L
    private const val INSTALL_SECONDS = 180L
    private const val CHANNEL = "update"
    private const val ID_UPDATE = 5

    val flow = MutableStateFlow(UpdateState())

    private val busy = AtomicBoolean()
    @Volatile private var retryAt = 0L
    @Volatile private var installRetryAt = 0L

    /** Cheap to call often. Downloads a new version whenever there is internet and installs it when nobody drives. */
    fun run(context: Context, force: Boolean = false) = work(context) { app ->
        val settings = Settings(app)
        var apk = downloaded(app)
        val now = System.currentTimeMillis()
        // The clock may have been moved back, so an answer from the future does not count.
        val due = now - settings.updateCheckedAt !in 0..CHECK_MS && SystemClock.elapsedRealtime() >= retryAt
        if ((force || due) && online(app)) {
            try {
                val release = parseRelease(request(LATEST) { it.bufferedReader().readText() }, READS_OTHER_APPS)
                if (release != null && isNewer(release.version, apk?.let(::versionOf) ?: installedVersion(app))) {
                    apk = download(app, release)
                    log(app, tr("Aktualizace ${release.version} je stažená", "Update ${release.version} is downloaded"))
                }
                settings.updateCheckedAt = now
                flow.update { it.copy(message = if (apk == null) tr("Máte nejnovější verzi", "You have the latest version") else null) }
            } catch (e: IOException) {
                failed(e)
            } catch (e: JSONException) {
                failed(e)
            }
        }
        flow.update { it.copy(ready = apk?.let(::versionOf)) }
        if (apk == null || !idle() || SystemClock.elapsedRealtime() < installRetryAt) return@work
        installRetryAt = SystemClock.elapsedRealtime() + INSTALL_RETRY_MS
        // After an update in the background Android would not give back the camera without root, nor a location that is
        // allowed only while using the app.
        val locationLost = Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
        val wouldStop = !settings.root && !settings.controller && settings.watching && (settings.signs || settings.dashcam || locationLost)
        if (wouldStop || !(settings.root || silent(app))) offer(app) else install(app, apk, settings.root)
    }

    /** Installs the downloaded version because the user asked for it. */
    fun installNow(context: Context) = work(context) { app ->
        downloaded(app)?.let { install(app, it, Settings(app).root) }
    }

    /** Called once by the new version. */
    fun onUpdated(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID_UPDATE)
        log(context, tr("Aplikace je aktualizovaná na ${installedVersion(context)}", "The app was updated to ${installedVersion(context)}"))
    }

    fun installedVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    private fun work(context: Context, block: (Context) -> Unit) {
        if (!busy.compareAndSet(false, true)) return
        val app = context.applicationContext
        thread(name = "app-update") {
            val awake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadarWatch:update")
            awake.acquire(WAKELOCK_MS)
            flow.update { it.copy(busy = true) }
            try {
                block(app)
            } finally {
                flow.update { it.copy(busy = false) }
                busy.set(false)
                if (awake.isHeld) awake.release()
            }
        }
    }

    private fun failed(e: Exception) {
        Log.w(TAG, "Update failed", e)
        retryAt = SystemClock.elapsedRealtime() + RETRY_MS
        flow.update { it.copy(message = tr("Aktualizaci se nepodařilo stáhnout: ${e.message}", "The update could not be downloaded: ${e.message}")) }
    }

    /** An update restarts the app, so never while someone drives, looks at it or while a video is being saved. */
    private fun idle(): Boolean {
        val state = WatchState.flow.value
        return state.mode != Mode.DRIVING && !state.dashcamSaving && !MainActivity.visible
    }

    private fun silent(app: Context) = Build.VERSION.SDK_INT >= 31 && app.packageManager.canRequestPackageInstalls()

    private fun online(app: Context): Boolean {
        val network = app.getSystemService(ConnectivityManager::class.java).let { it.getNetworkCapabilities(it.activeNetwork) } ?: return false
        return network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            (Build.VERSION.SDK_INT < 28 || network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING))
    }

    private fun folder(app: Context) = File(app.createDeviceProtectedStorageContext().filesDir, "update").apply { mkdirs() }

    private fun versionOf(apk: File) = apk.name.removeSuffix(".apk")

    /** The newest verified download. Removes the ones that are already installed. */
    private fun downloaded(app: Context): File? {
        val installed = installedVersion(app)
        val (newer, old) = folder(app).listFiles().orEmpty().filter { it.name.endsWith(".apk") }.partition { isNewer(versionOf(it), installed) }
        old.forEach(File::delete)
        return newer.reduceOrNull { a, b -> if (isNewer(versionOf(b), versionOf(a))) b else a }
    }

    private fun download(app: Context, release: Release): File {
        val part = File(folder(app), "download.part")
        val digest = MessageDigest.getInstance("SHA-256")
        request(release.url) { input ->
            part.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > release.size) throw IOException(tr("soubor je větší, než má být", "the file is bigger than it should be"))
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != release.sha256) throw IOException(tr("soubor je poškozený", "the file is damaged"))
        // A wrongly labelled release would be downloaded and installed over and over.
        val info = app.packageManager.getPackageArchiveInfo(part.path, 0)
        if (info == null || info.packageName != app.packageName || info.versionName != release.version) throw IOException(tr("vydání obsahuje jinou verzi", "the release contains another version"))
        val apk = File(folder(app), "${release.version}.apk")
        if (!part.renameTo(apk)) throw IOException(tr("soubor nejde uložit", "the file cannot be saved"))
        return apk
    }

    private fun <T> request(url: String, read: (InputStream) -> T): T {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "RadarWatch (Android)")
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }

    /** The process ends with success, so everything after this call only deals with failures. */
    private fun install(app: Context, apk: File, root: Boolean) {
        if (root && RootOps.install(apk, INSTALL_SECONDS)) return
        try {
            commit(app, apk)
        } catch (e: IOException) {
            onInstallFailed(app, e.message)
        } catch (e: SecurityException) {
            onInstallFailed(app, e.message)
        }
    }

    @SuppressLint("RequestInstallPackagesPolicy")
    private fun commit(app: Context, apk: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(app.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite("app", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            // The system fills in the result, so the intent must stay mutable; it is explicit.
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val result = PendingIntent.getBroadcast(app, 0, Intent(app, InstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable)
            session.commit(result.intentSender)
        }
    }

    internal fun onInstallFailed(context: Context, reason: String?) {
        val text = tr("Aktualizaci nejde nainstalovat: $reason", "The update could not be installed: $reason")
        log(context, text)
        flow.update { it.copy(message = text) }
    }

    /** Asks for a tap in the app, where the button is. */
    internal fun offer(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Aktualizace aplikace", "App updates"), NotificationManager.IMPORTANCE_LOW))
        manager.notify(
            ID_UPDATE,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_radar)
                .setContentTitle(tr("Aktualizace je připravená", "An update is ready"))
                .setContentText(tr("Klepněte a nainstalujte ji v aplikaci", "Tap to install it in the app"))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .build(),
        )
    }

    private fun log(context: Context, text: String) {
        Log.i(TAG, text)
        CameraDb.get(context).log(System.currentTimeMillis(), text)
        WatchState.flow.update { it.copy(eventVersion = it.eventVersion + 1) }
    }
}

/** Hears from Android how the installation went. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (MainActivity.visible && question != null) {
                    context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    AppUpdater.offer(context)
                }
            }
            else -> AppUpdater.onInstallFailed(context, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }
}
