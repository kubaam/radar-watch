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
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ambry.radarwatch.R
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.AlertLevel
import com.ambry.radarwatch.core.AlertType
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.GroupCode
import com.ambry.radarwatch.core.LinkCode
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
import java.io.Closeable
import java.io.File
import com.ambry.radarwatch.core.isNewer
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
    /** The clip coming from the dash phone and how many percent of it are here. */
    val download: Pair<String, Int>? = null,
) {
    companion object {
        val flow = MutableStateFlow(LinkState())
    }
}

/**
 * Keeps an encrypted connection to the one phone chosen by the user: over the hotspot of the controlling phone, which
 * leaves its Bluetooth to the car radio, or over Bluetooth between paired phones.
 * The dash phone calls, the controlling phone only waits, which costs it next to no battery.
 */
class LinkService : Service() {
    private lateinit var settings: Settings
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main)
    private var link: Link? = null
    private var announcedNear: Boolean? = null

    /** With a beacon only what the beacon announced can be called off; at home the phones just share a Wi-Fi. */
    private val announceGone = Runnable { if (watcher == null || announcedNear == true) announceNear(false) }

    /** The controlling phone lies in a pocket, but the dash phone hangs up when it hears nothing for a while. */
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadarWatch:link").apply { setReferenceCounted(false) }
    }
    private val bluetoothSwitched = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            beacon?.forget()
            watcher?.forget()
        }
    }
    private var announcedMs = 0L
    private var announcements = 0

    /** Only for a link over Wi-Fi: how the phones find out about each other before there is any network. */
    private var beacon: DashBeacon? = null
    private var watcher: BeaconWatcher? = null
    private val keepBeacon = object : Runnable {
        override fun run() {
            val driving = WatchState.flow.value.mode == Mode.DRIVING
            if (driving) beacon?.keepOn() else beacon?.off()
            if (driving && beacon != null && settings.root && getSystemService(BluetoothManager::class.java).adapter?.isEnabled == false) {
                thread { RootOps.switchBluetoothOn() }
            }
            if (LinkState.flow.value.connected) watcher?.off() else watcher?.keepOn()
            mainHandler.postDelayed(this, BEACON_CHECK_MS)
        }
    }

    /** The dash phone checks for updates in its watching service, which does not run here. */
    private val checkUpdate = object : Runnable {
        override fun run() {
            if (settings.controller) AppUpdater.run(this@LinkService)
            LogUploader.run(this@LinkService)
            mainHandler.postDelayed(this, UPDATE_CHECK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DebugLog.open(this)
        settings = Settings(this)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_LINK, tr("Propojení telefonů", "Linked phones"), NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_NEAR, tr("Dash telefon v dosahu", "Dash phone in range"), NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) },
        )
        mainHandler.postDelayed(checkUpdate, 60_000L)
        ContextCompat.registerReceiver(this, bluetoothSwitched, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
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
            stopBeacon()
            LinkCode.parse(address)?.let { code ->
                if (controller) watcher = BeaconWatcher(this, code) { mainHandler.post(::onBeacon) } else beacon = DashBeacon(this, code)
                mainHandler.post(keepBeacon)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        link?.close()
        link = null
        stopBeacon()
        unregisterReceiver(bluetoothSwitched)
        wakeLock.release()
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        LinkState.flow.value = LinkState()
        super.onDestroy()
    }

    private fun stopBeacon() {
        mainHandler.removeCallbacks(keepBeacon)
        beacon?.off()
        watcher?.off()
        beacon = null
        watcher = null
    }

    /** The dash phone is near but has no network yet: the notification makes a routine of the phone turn the hotspot on. */
    private fun onBeacon() {
        if (watcher == null || LinkState.flow.value.connected) return
        wakeLock.acquire(AWAKE_MS)
        mainHandler.removeCallbacks(announceGone)
        mainHandler.postDelayed(announceGone, GONE_AFTER_BEACON_MS)
        // The routine may have missed it, but whoever turned the hotspot off on purpose must be left in peace.
        if (announcedNear == true && (announcements >= MAX_ANNOUNCEMENTS || SystemClock.elapsedRealtime() - announcedMs < ANNOUNCE_AGAIN_MS)) return
        if (announcedNear == true) announcedNear = null else announcements = 0
        announceNear(true)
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
        // The message would stay for as long as the phones are apart.
        LinkState.flow.update { it.copy(connected = connected, message = null, download = null) }
        DebugLog.add(if (connected) "Linked phone connected" else "Linked phone disconnected")
        mainHandler.post {
            if (link == null) return@post // Destroyed meanwhile.
            getSystemService(NotificationManager::class.java).notify(ID_LINK, notification())
            mainHandler.removeCallbacks(announceGone)
            if (!controller) return@post
            // A short dropout must not switch the hotspot off.
            if (connected) {
                announcements = 0
                if (watcher == null) announceNear(true)
            } else {
                if (watcher != null) wakeLock.acquire(GONE_AFTER_BEACON_MS + AWAKE_MS)
                mainHandler.postDelayed(announceGone, if (watcher != null) GONE_AFTER_BEACON_MS else GONE_AFTER_MS)
            }
        }
        if (!connected && controller) WatchState.flow.value = WatchState()
        // While capturing, the monitor script owns the Wi-Fi switch and turns it back on itself.
        if (connected && !controller && settings.root && !settings.monitor) RootOps.switchWifiOn()
    }

    /** Routines of Samsung phones can react to these two texts and switch the hotspot. */
    private fun announceNear(near: Boolean) {
        if (announcedNear == near) return
        announcedNear = near
        announcedMs = SystemClock.elapsedRealtime()
        announcements++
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
        private val code = LinkCode.parse(address)
        private val adapter: BluetoothAdapter? = getSystemService(BluetoothManager::class.java).adapter
        @Volatile private var closed = false
        @Volatile private var open: Closeable? = null
        private val installedVersion = AppUpdater.installedVersion(this@LinkService)
        private var lastSent = ""
        private var events = emptyList<Pair<Long, String>>()
        private var eventsOf = -1
        private var checkedMs = 0L
        private val clips = DashcamStorage(this@LinkService)
        private val logsDir = DebugLog.receivedDir(this@LinkService)
        /** Files for the other phone. It asks for one piece after another, so there is never more than one. */
        private val answers = LinkedBlockingQueue<String>()
        private var askedForFiles = false
        @Volatile private var listedMs = 0L
        private var publishTries = 0
        private val askForFiles = Runnable {
            listedMs = SystemClock.elapsedRealtime()
            send("files", true)
        }
        private val receiver = FileReceiver(
            clips.incomingDir, logsDir, wantsClips = { settings.receiveClips }, isDone = settings::hasReceived, hasRoom = clips::hasRoomFor,
        ) { file ->
            publishTries = 0
            clips.keepReceived(file).also { if (it) settings.addReceived(file.name) }
        }

        init {
            if (controller) forgetOtherPhone()
        }

        /** The log of a phone linked earlier would mix with the new one. */
        private fun forgetOtherPhone() {
            val owner = File(logsDir, "owner")
            val id = address.hashCode().toString()
            try {
                if (owner.exists() && owner.readText() == id) return
                logsDir.deleteRecursively()
                logsDir.mkdirs()
                owner.writeText(id)
            } catch (e: IOException) {
                Log.w(TAG, "The old log stays: ${e.message}")
            }
        }

        private val worker = thread(name = "link") { run() }

        fun close() {
            closed = true
            closeQuietly()
            worker.interrupt()
        }

        private fun closeQuietly() {
            try {
                open?.close()
            } catch (e: IOException) {
                Log.i(TAG, "Closing the link: ${e.message}")
            }
        }

        /** Remembers what to close when the link ends meanwhile. */
        private fun <T : Closeable> T.kept(): T {
            open = this
            if (closed) closeQuietly()
            return this
        }

        private fun run() {
            try {
                while (!closed) {
                    try {
                        val opened = when {
                            code != null -> if (controller) WifiServer(code).kept().use { it.accept() } else callOverWifi(code)
                            controller -> waitForCall()
                            else -> call()
                        }
                        if (opened != null) talk(opened.kept())
                    } catch (e: IOException) { // Out of range or the radio is off.
                        Log.d(TAG, "Link: ${e.message}")
                    } catch (e: SecurityException) {
                        Log.w(TAG, "The link needs the Bluetooth permission", e)
                    } finally {
                        closeQuietly()
                    }
                    if (!closed) rest()
                }
            } catch (e: InterruptedException) {
                Log.d(TAG, "Link closed")
            }
        }

        /** Waits before the next try. A parked phone tries only now and then, but the start of a ride ends the wait at once. */
        private fun rest() {
            val mode = WatchState.flow.value.mode
            when {
                controller -> Thread.sleep(3_000)
                mode == Mode.DRIVING -> Thread.sleep(if (code != null) 5_000 else 15_000)
                else -> runBlocking {
                    withTimeoutOrNull(if (mode == Mode.PARKED) 180_000L else 60_000L) { WatchState.flow.first { it.mode == Mode.DRIVING } }
                }
            }
        }

        /** The hotspot of the other phone, or any Wi-Fi that both phones are on. Works also when it has no internet. */
        private fun callOverWifi(code: LinkCode): Wire {
            val connectivity = getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION") // The replacement reports changes, while the question here is what there is now.
            val networks = connectivity.allNetworks.filter {
                connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
            if (networks.isEmpty()) {
                // While capturing, the monitor script owns the Wi-Fi switch.
                val wifi = applicationContext.getSystemService(WifiManager::class.java)
                if (settings.root && !settings.monitor && !wifi.isWifiEnabled) RootOps.switchWifiOn()
                throw IOException("No Wi-Fi")
            }
            var failure = IOException("No Wi-Fi")
            for (network in networks) try {
                val gateway = connectivity.getLinkProperties(network)?.routes.orEmpty()
                    .firstNotNullOfOrNull { route -> route.gateway?.takeIf { route.isDefaultRoute && it is Inet4Address } }
                return callOverWifi(code, gateway, EVERYBODY, prepare = network::bindSocket, connect = network.socketFactory::createSocket)
            } catch (e: IOException) {
                failure = e
            }
            throw failure
        }

        private fun call(): Wire? {
            val bluetooth = adapter?.takeIf { it.isEnabled } ?: return null
            // The secure variant demands the encryption key from pairing.
            val opened = bluetooth.getRemoteDevice(address).createRfcommSocketToServiceRecord(SERVICE).kept()
            opened.connect()
            return BluetoothWire(opened)
        }

        private fun waitForCall(): Wire? {
            val bluetooth = adapter?.takeIf { it.isEnabled } ?: return null
            val opened = bluetooth.listenUsingRfcommWithServiceRecord("Radar Watch", SERVICE).kept().use { it.accept() }.kept()
            if (opened.remoteDevice.address != address) {
                Log.w(TAG, "Refused a link from another phone")
                return null
            }
            return BluetoothWire(opened)
        }

        private fun talk(wire: Wire) {
            outbox.clear()
            answers.clear()
            askedForFiles = false
            lastSent = ""
            checkedMs = 0
            onConnection(true, controller)
            val writer = thread(name = "link-writer") {
                try {
                    while (true) wire.send(if (controller) outbox.poll(HEARTBEAT_MS, TimeUnit.MILLISECONDS).orEmpty() else nextSnapshot())
                } catch (e: IOException) {
                    Log.d(TAG, "Link: ${e.message}")
                } catch (e: InterruptedException) {
                    Log.d(TAG, "Link writer finished")
                }
            }
            try {
                while (true) {
                    val line = wire.receive() ?: break
                    if (controller && code != null) wakeLock.acquire(AWAKE_MS)
                    if (line.isEmpty()) continue
                    try {
                        when {
                            !controller -> JSONObject(line).let { if (!giveFiles(it, wire is BluetoothWire)) obey(it) }
                            line.startsWith(FILE_LINE) -> takeFiles(line.substring(FILE_LINE.length), wire is BluetoothWire)
                            else -> {
                                show(decodeSnapshot(line))
                                // An older dash phone would not understand.
                                if (!askedForFiles && !isNewer(FILES_SINCE, LinkState.flow.value.version ?: "0")) {
                                    askedForFiles = true
                                    askForFiles.run()
                                }
                            }
                        }
                    } catch (e: JSONException) {
                        Log.w(TAG, "The other phone sent something unknown", e)
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "The other phone sent something unknown", e)
                    }
                }
            } finally {
                writer.interrupt()
                mainHandler.removeCallbacksAndMessages(receiver)
                closeQuietly()
                onConnection(false, controller)
            }
        }

        /** Waits until something on the screen changes, at most once a second. Empty when nothing did for a while. */
        private fun nextSnapshot(): String {
            val endMs = SystemClock.elapsedRealtime() + HEARTBEAT_MS
            while (SystemClock.elapsedRealtime() < endMs) {
                val untilCheck = checkedMs + 1_000 - SystemClock.elapsedRealtime()
                if (untilCheck > 0) {
                    answers.poll(untilCheck, TimeUnit.MILLISECONDS)?.let { return it }
                    continue
                }
                checkedMs = SystemClock.elapsedRealtime()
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
            }
            return ""
        }

        /** Answers the other phone when it wants files, false when it wants something else. */
        private fun giveFiles(command: JSONObject, bluetooth: Boolean): Boolean {
            when (command.getString(NAME)) {
                "files" -> {
                    val given = clips.isUnlocked() && hasPower()
                    val logs = DebugLog.files(DebugLog.ownDir(this@LinkService)).map { Offer(it.name, it.length()) }
                    answers += encodeOffers(logs + if (hasPower()) clips.savedClips().take(MAX_OFFERS) else emptyList(), complete = given)
                }
                "fetch" -> {
                    // A parked phone would fall asleep in the middle of a clip.
                    wakeLock.acquire(AWAKE_MS)
                    val wanted = command.getJSONObject(VALUE)
                    val name = wanted.getString("name")
                    val at = wanted.getLong("at").coerceAtLeast(0)
                    val max = if (!bluetooth) WIFI_PART else if (rides()) RIDE_PART else BLUETOOTH_PART
                    val data = if (DebugLog.isLog(name)) readLog(name, at, max) else clips.readClip(name, at, max)
                    answers += encodePart(name, at, data)
                }
                else -> return false
            }
            return true
        }

        /** Clips may take hours, which must not leave a parked phone with an empty battery. */
        private fun hasPower(): Boolean {
            val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return true
            return battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 ||
                battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) >= CLIPS_BATTERY
        }

        private fun readLog(name: String, at: Long, max: Int): ByteArray = try {
            readPart(File(DebugLog.ownDir(this@LinkService), name), at, max)
        } catch (e: IOException) {
            Log.w(TAG, "$name cannot be read: ${e.message}")
            ByteArray(0)
        }

        private fun rides(): Boolean = WatchState.flow.value.let { it.mode == Mode.DRIVING && (it.fix?.speedKph ?: 0.0) > 5 }

        private fun takeFiles(line: String, bluetooth: Boolean) {
            val ask = receiver.onLine(line)
            val now = SystemClock.elapsedRealtime()
            LinkState.flow.update { it.copy(download = receiver.progress) }
            if (ask == null) {
                DebugLog.prune(logsDir)
                // What the gallery refuses for good would be copied again and again.
                if (clips.hasWaiting() && clips.isUnlocked() && publishTries < MAX_PUBLISH_TRIES && !clips.publishWaiting()) publishTries++
                later(FILES_AGAIN_MS, askForFiles)
                return
            }
            wakeLock.acquire(AWAKE_MS)
            // The log grows during a long download, and new clips come. The answer continues the download.
            val next = if (now - listedMs >= FILES_AGAIN_MS) askForFiles else Runnable { send("fetch", JSONObject().put("name", ask.name).put("at", ask.at)) }
            // Over Bluetooth a download takes time from listening for the police, so during a ride it only trickles.
            if (bluetooth && rides()) later(RIDE_PAUSE_MS, next) else next.run()
        }

        /** Marked with [receiver], so that the end of this connection cancels it. */
        private fun later(delayMs: Long, what: Runnable) {
            mainHandler.postAtTime(what, receiver, SystemClock.uptimeMillis() + delayMs)
        }
    }

    private fun show(snapshot: Snapshot) {
        LinkState.flow.update { it.copy(options = snapshot.options, version = snapshot.version, events = snapshot.events, message = snapshot.message) }
        WatchState.flow.value = snapshot.state
    }

    /** Answer to the last command, shown on the controlling phone for a while: it lies over the map and may soon not be true. */
    @Volatile private var reply: String? = null
        set(value) {
            field = value
            mainHandler.removeCallbacks(forgetReply)
            if (value != null) mainHandler.postDelayed(forgetReply, REPLY_MS)
        }
    private val forgetReply: Runnable = Runnable { reply = null }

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
            "alert" -> {
                val (type, level) = command.getString(VALUE).split(':', limit = 2)
                settings.setLevel(AlertType.valueOf(type), AlertLevel.valueOf(level))
            }
            // From a phone with 1.7.2 or older.
            "signals" -> allow(on, AlertType.SIGNAL)
            "zones" -> allow(on, AlertType.ZONE)
            "traffic" -> allow(on, *AlertType.entries.filter { it.kind?.isTraffic == true }.toTypedArray())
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

    private fun allow(on: Boolean, vararg types: AlertType) {
        for (type in types) settings.setLevel(type, if (on) type.defaultLevel else AlertLevel.OFF)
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
        private const val MAX_OFFERS = 200
        private const val MAX_PUBLISH_TRIES = 5
        /** Percent of the battery that lets clips go without a charger. */
        private const val CLIPS_BATTERY = 50
        private const val FILES_AGAIN_MS = 15_000L
        private const val WIFI_PART = 256 * 1024
        private const val BLUETOOTH_PART = 64 * 1024
        private const val RIDE_PART = 16 * 1024
        private const val RIDE_PAUSE_MS = 1_000L
        private const val UPDATE_CHECK_MS = 5 * 60_000L
        const val HEARTBEAT_MS = 5_000L
        private const val AWAKE_MS = 30_000L
        private const val REPLY_MS = 20_000L
        private const val BEACON_CHECK_MS = 5_000L
        private const val GONE_AFTER_BEACON_MS = 3 * 60_000L
        private const val ANNOUNCE_AGAIN_MS = 2 * 60_000L
        private const val MAX_ANNOUNCEMENTS = 3
        private val EVERYBODY = InetAddress.getByAddress(ByteArray(4) { -1 })
        private const val FORWARD_MS = 500L
        private const val GONE_AFTER_MS = 45_000L
        private const val NAME = "name"
        private const val VALUE = "value"
        private val SERVICE = UUID.fromString("5b1c7f0e-3d0a-4b57-9a53-6f2d8c1e94aa")
        private val ACTIONS = setOf(
            WatchService.ACTION_REPORT, WatchService.ACTION_PATROL, WatchService.ACTION_RESTORE, WatchService.ACTION_UPDATE,
            WatchService.ACTION_SAVE_DASHCAM,
        ) + DashcamBufferPolicy.ALLOWED_BUFFER_MINUTES.map(WatchService::saveAction) + CameraKind.TRAFFIC.map(WatchService::trafficAction)
        private val outbox = LinkedBlockingQueue<String>()

        /** Sends a command to the dash phone. */
        fun send(name: String, value: Any) {
            outbox += JSONObject().put(NAME, name).put(VALUE, value).toString()
        }

        /** Also picks up a changed choice of the other phone. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, LinkService::class.java))
        }

        /** After a new permission, which the running service would not notice. */
        fun restart(context: Context) {
            stop(context)
            start(context)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LinkService::class.java))
        }
    }
}
