package com.ambry.radarwatch.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ambry.radarwatch.R
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.GroupCode
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.REPORTING_APPS
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.SpeedingAlarm
import com.ambry.radarwatch.core.tr
import com.ambry.radarwatch.data.CameraDb
import com.ambry.radarwatch.data.Settings
import com.ambry.radarwatch.ui.MainActivity
import com.ambry.radarwatch.ui.readOptions
import java.io.IOException
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject

/** The link between the dash phone and the phone that controls it. */
data class LinkState(
    val connected: Boolean = false,
    /** Filled in only on the controlling phone. */
    val options: Options = Options(),
    val events: List<Pair<Long, String>> = emptyList(),
    val message: String? = null,
    /** Version of the app in the dash phone, null when it is too old to say. */
    val version: String? = null,
) {
    companion object {
        val flow = MutableStateFlow(LinkState())
    }
}

/**
 * Keeps an encrypted Bluetooth connection to the one paired phone chosen by the user. Neither phone
 * advertises itself: a paired phone can be called by its address without being visible to others.
 * The dash phone calls, the controlling phone only waits, which costs it next to no battery.
 */
class LinkService : Service() {
    private lateinit var settings: Settings
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main)
    private var link: Link? = null
    private var announcedNear: Boolean? = null
    private val announceGone = Runnable { announceNear(false) }

    /** The dash phone checks for updates in its watching service, which does not run here. */
    private val checkUpdate = object : Runnable {
        override fun run() {
            if (settings.controller) AppUpdater.run(this@LinkService)
            mainHandler.postDelayed(this, UPDATE_CHECK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_LINK, tr("Propojení telefonů", "Linked phones"), NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_NEAR, tr("Dash telefon v dosahu", "Dash phone in range"), NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) },
        )
        mainHandler.postDelayed(checkUpdate, 60_000L)
        // The navigation usually runs in the phone in the hand, but the dash phone is the one that warns.
        scope.launch {
            var sentMs = 0L
            AppReportListener.reports.collect { (app, text) ->
                val now = SystemClock.elapsedRealtime()
                // Versions up to 1.3 do not know the command and would set all detectors up again each time.
                val understood = LinkState.flow.value.connected && WatchState.flow.value.hiddenCount != null
                if (!settings.controller || !understood || now - sentMs < FORWARD_MS) return@collect
                sentMs = now
                send("app", JSONObject().put("from", app).put("text", text))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val address = settings.linkAddress
        val allowed = goForeground()
        if (!allowed || address.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val controller = settings.controller
        if (link?.address != address || link?.controller != controller) {
            link?.close()
            link = Link(address, controller)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        link?.close()
        link = null
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        LinkState.flow.value = LinkState()
        super.onDestroy()
    }

    private fun goForeground(): Boolean {
        return try {
            @SuppressLint("InlinedApi") // ServiceCompat ignores the type on older versions.
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            ServiceCompat.startForeground(this, ID_LINK, notification(), type)
            true
        } catch (e: SecurityException) {
            Log.e(TAG, "The link is not allowed", e)
            false
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Android refused the link from the background", e)
            false
        }
    }

    private fun notification(): Notification {
        val connected = LinkState.flow.value.connected
        val other = if (settings.controller) tr("Dash telefon", "Dash phone") else tr("Ovládací telefon", "Controlling phone")
        return NotificationCompat.Builder(this, CHANNEL_LINK)
            .setSmallIcon(R.drawable.ic_radar)
            .setContentTitle(if (connected) tr("$other je připojený", "$other is connected") else tr("$other není v dosahu", "$other is out of range"))
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    private fun onConnection(connected: Boolean, controller: Boolean) {
        LinkState.flow.update { it.copy(connected = connected) }
        mainHandler.post {
            if (link == null) return@post // Destroyed meanwhile.
            getSystemService(NotificationManager::class.java).notify(ID_LINK, notification())
            mainHandler.removeCallbacks(announceGone)
            if (!controller) return@post
            // A short dropout must not switch the hotspot off.
            if (connected) announceNear(true) else mainHandler.postDelayed(announceGone, GONE_AFTER_MS)
        }
        if (!connected && controller) WatchState.flow.value = WatchState()
        // While capturing, the monitor script owns the Wi-Fi switch and turns it back on itself.
        if (connected && !controller && settings.root && !settings.monitor) RootOps.switchWifiOn()
    }

    /** Routines of Samsung phones can react to these two texts and switch the hotspot. */
    private fun announceNear(near: Boolean) {
        if (announcedNear == near) return
        announcedNear = near
        val notification = NotificationCompat.Builder(this, CHANNEL_NEAR)
            .setSmallIcon(R.drawable.ic_radar)
            .setContentTitle(if (near) tr("Dash telefon je v dosahu", "Dash phone is in range") else tr("Dash telefon je pryč", "Dash phone is gone"))
            .setAutoCancel(true)
            .build()
        val manager = getSystemService(NotificationManager::class.java)
        manager.cancel(ID_NEAR)
        manager.notify(ID_NEAR, notification)
    }

    /** One configured link with its thread; reconnects until closed. */
    @SuppressLint("MissingPermission") // A missing permission ends in SecurityException, which is handled.
    private inner class Link(val address: String, val controller: Boolean) {
        @Volatile private var closed = false
        @Volatile private var socket: BluetoothSocket? = null
        @Volatile private var server: BluetoothServerSocket? = null
        private val adapter: BluetoothAdapter? = getSystemService(BluetoothManager::class.java).adapter
        private val installedVersion = AppUpdater.installedVersion(this@LinkService)
        private var lastSent = ""
        private var events = emptyList<Pair<Long, String>>()
        private var eventsOf = -1
        private val worker = thread(name = "link") { run() }

        fun close() {
            closed = true
            closeQuietly()
            worker.interrupt()
        }

        private fun closeQuietly() {
            for (open in listOf(socket, server)) try {
                open?.close()
            } catch (e: IOException) {
                Log.i(TAG, "Closing the link: ${e.message}")
            }
        }

        private fun run() {
            try {
                while (!closed) {
                    try {
                        val opened = if (controller) waitForCall() else call()
                        if (opened != null) talk(opened)
                    } catch (e: IOException) { // Out of range or Bluetooth is off.
                        Log.d(TAG, "Link: ${e.message}")
                    } catch (e: SecurityException) {
                        Log.w(TAG, "The link needs the Bluetooth permission", e)
                    } finally {
                        closeQuietly()
                    }
                    if (!closed) Thread.sleep(if (controller) 3_000 else if (WatchState.flow.value.mode == Mode.DRIVING) 15_000 else 60_000)
                }
            } catch (e: InterruptedException) {
                Log.d(TAG, "Link closed")
            }
        }

        private fun call(): BluetoothSocket? {
            val bluetooth = adapter?.takeIf { it.isEnabled } ?: return null
            // The secure variant demands the encryption key from pairing.
            val opened = bluetooth.getRemoteDevice(address).createRfcommSocketToServiceRecord(SERVICE)
            socket = opened
            opened.connect()
            return opened
        }

        private fun waitForCall(): BluetoothSocket? {
            val bluetooth = adapter?.takeIf { it.isEnabled } ?: return null
            val listening = bluetooth.listenUsingRfcommWithServiceRecord("Radar Watch", SERVICE)
            server = listening
            val opened = listening.accept()
            socket = opened
            listening.close()
            if (opened.remoteDevice.address != address) {
                Log.w(TAG, "Refused a link from another phone")
                return null
            }
            return opened
        }

        private fun talk(opened: BluetoothSocket) {
            outbox.clear()
            lastSent = ""
            onConnection(true, controller)
            val writer = thread(name = "link-writer") {
                try {
                    val out = opened.outputStream.bufferedWriter()
                    while (true) {
                        val line = if (controller) outbox.take() else nextSnapshot()
                        out.write(line)
                        out.newLine()
                        out.flush()
                    }
                } catch (e: IOException) {
                    Log.d(TAG, "Link: ${e.message}")
                } catch (e: InterruptedException) {
                    Log.d(TAG, "Link writer finished")
                }
            }
            try {
                opened.inputStream.bufferedReader().forEachLine { line ->
                    try {
                        if (controller) show(decodeSnapshot(line)) else obey(JSONObject(line))
                    } catch (e: JSONException) {
                        Log.w(TAG, "The other phone sent something unknown", e)
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "The other phone sent something unknown", e)
                    }
                }
            } finally {
                writer.interrupt()
                closeQuietly()
                onConnection(false, controller)
            }
        }

        /** Waits until something on the screen changes, at most once a second. */
        private fun nextSnapshot(): String {
            while (true) {
                val state = WatchState.flow.value
                if (state.eventVersion != eventsOf) {
                    events = CameraDb.get(this@LinkService).recentEvents(EVENTS)
                    eventsOf = state.eventVersion
                }
                val line = Snapshot(state, readOptions(this@LinkService, settings), events, reply, installedVersion).encode()
                if (line != lastSent) {
                    lastSent = line
                    return line
                }
                Thread.sleep(1_000)
            }
        }
    }

    private fun show(snapshot: Snapshot) {
        LinkState.flow.update { it.copy(options = snapshot.options, version = snapshot.version, events = snapshot.events, message = snapshot.message) }
        WatchState.flow.value = snapshot.state
    }

    /** Answer to the last command, shown on the controlling phone. */
    @Volatile private var reply: String? = null

    private fun obey(command: JSONObject) {
        if (command.getString(NAME) == "app") { // Comes by itself, so it must not erase the answer to a real command.
            val report = command.getJSONObject(VALUE)
            val app = report.getString("from").takeIf { it in REPORTING_APPS.values } ?: return
            AppReportListener.reports.tryEmit(app to report.getString("text").take(AppReportListener.MAX_TEXT))
            return
        }
        reply = null
        val on = command.optBoolean(VALUE)
        var action: String? = null
        when (val name = command.getString(NAME)) {
            "sound" -> settings.sound = SoundMode.valueOf(command.getString(VALUE))
            "screen" -> settings.screen = ScreenMode.valueOf(command.getString(VALUE))
            "warn" -> settings.warnMeters = command.getInt(VALUE).takeIf { it in AlertEngine.WARN_METERS } ?: 0
            "speeding" -> settings.speedingMargin = command.getInt(VALUE).takeIf { it in SpeedingAlarm.MARGINS } ?: 0
            "minutes" -> settings.dashcamMinutes = DashcamBufferPolicy.sanitizeBufferMinutes(command.getInt(VALUE))
            "volume" -> settings.volume = command.getInt(VALUE).takeIf { it in Options.VOLUMES } ?: 100
            "quiet" -> settings.quietAtLimit = on
            "signals" -> settings.warnSignals = on
            "zones" -> settings.warnZones = on
            "radio" -> settings.radio = on
            "monitor" -> settings.monitor = on
            "signs" -> if (!on || allowed(Manifest.permission.CAMERA)) settings.signs = on
            "dashcam" -> if (!on || allowed(Manifest.permission.CAMERA)) settings.dashcam = on
            "audio" -> if (!on || allowed(Manifest.permission.RECORD_AUDIO)) settings.dashcamAudio = on
            "watching" -> {
                settings.watching = on
                if (settings.root) RootOps.setWatched(on)
                if (!on) WatchService.stop(this)
            }
            "group" -> settings.group = GroupCode.parse(command.getString(VALUE))?.text.orEmpty()
            "hide" -> {
                WatchService.hide(command.getString(VALUE))
                return
            }
            "location" -> if (!settings.root || !RootOps.switchLocationOn()) reply = tr("Polohu zapněte přímo v dash telefonu.", "Turn location on directly in the dash phone.")
            "do" -> action = command.getString(VALUE).takeIf { it in ACTIONS }
            else -> Log.w(TAG, "Unknown command $name")
        }
        if (settings.watching && !WatchService.command(this, settings, action)) {
            reply = tr("Android nedovolil spustit hlídání z pozadí. Otevřete aplikaci v dash telefonu.", "Android refused to start watching from the background. Open the app in the dash phone.")
        }
    }

    private fun allowed(permission: String): Boolean {
        val granted = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
        if (!granted) reply = tr("Poprvé to zapněte přímo v dash telefonu, zeptá se na oprávnění.", "Turn this on in the dash phone the first time, it will ask for a permission.")
        return granted
    }

    companion object {
        private const val TAG = "RadarWatch"
        private const val CHANNEL_LINK = "link"
        private const val CHANNEL_NEAR = "near"
        private const val ID_LINK = 3
        private const val ID_NEAR = 4
        private const val EVENTS = 15
        private const val UPDATE_CHECK_MS = 30 * 60_000L
        private const val FORWARD_MS = 2_000L
        private const val GONE_AFTER_MS = 45_000L
        private const val NAME = "name"
        private const val VALUE = "value"
        private val SERVICE = UUID.fromString("5b1c7f0e-3d0a-4b57-9a53-6f2d8c1e94aa")
        private val ACTIONS = setOf(
            WatchService.ACTION_REPORT, WatchService.ACTION_PATROL, WatchService.ACTION_RESTORE, WatchService.ACTION_UPDATE,
            WatchService.ACTION_SAVE_DASHCAM,
        )
        private val outbox = LinkedBlockingQueue<String>()

        /** Sends a command to the dash phone. */
        fun send(name: String, value: Any) {
            outbox += JSONObject().put(NAME, name).put(VALUE, value).toString()
        }

        /** Also picks up a changed choice of the other phone. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, LinkService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LinkService::class.java))
        }
    }
}
