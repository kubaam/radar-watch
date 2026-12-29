package com.ambry.radarwatch.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings.canDrawOverlays
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.os.HandlerCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.ambry.radarwatch.R
import com.ambry.radarwatch.core.AlertEngine
import com.ambry.radarwatch.core.CameraAhead
import com.ambry.radarwatch.core.CameraAlert
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.FixFilter
import com.ambry.radarwatch.core.GroupCode
import com.ambry.radarwatch.core.HidePrompt
import com.ambry.radarwatch.core.IncidentDetector
import com.ambry.radarwatch.core.LinkCode
import com.ambry.radarwatch.core.Patrol
import com.ambry.radarwatch.core.PatrolBoard
import com.ambry.radarwatch.core.AlertLevel
import com.ambry.radarwatch.core.AlertType
import com.ambry.radarwatch.core.type
import com.ambry.radarwatch.core.reportedKind
import com.ambry.radarwatch.ui.alertPicture
import com.ambry.radarwatch.core.ReportFilter
import com.ambry.radarwatch.core.RoadLimits
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.RadioSignatures
import com.ambry.radarwatch.core.RoadAhead
import com.ambry.radarwatch.core.SectionEvent
import com.ambry.radarwatch.core.SectionTracker
import com.ambry.radarwatch.core.SpeedCamera
import com.ambry.radarwatch.core.SpeedingAlarm
import com.ambry.radarwatch.core.Tone
import com.ambry.radarwatch.core.TrackPoint
import com.ambry.radarwatch.core.TripMeter
import com.ambry.radarwatch.core.AlertNote
import com.ambry.radarwatch.core.Countries
import com.ambry.radarwatch.core.RadioNews
import com.ambry.radarwatch.core.RadioTracker
import com.ambry.radarwatch.core.alertNote
import com.ambry.radarwatch.core.Units
import com.ambry.radarwatch.core.distanceMeters
import com.ambry.radarwatch.core.isSameDeviceAs
import com.ambry.radarwatch.core.lastingCamera
import com.ambry.radarwatch.core.legalWarning
import com.ambry.radarwatch.core.staysLit
import com.ambry.radarwatch.core.isPolice
import com.ambry.radarwatch.core.mostImportant
import com.ambry.radarwatch.core.oneForEachDevice
import com.ambry.radarwatch.core.reportMeters
import com.ambry.radarwatch.core.reportSubject
import com.ambry.radarwatch.core.mayCaptureWifi
import com.ambry.radarwatch.core.tr
import com.ambry.radarwatch.data.CameraDb
import com.ambry.radarwatch.data.CameraUpdater
import com.ambry.radarwatch.data.Settings
import com.ambry.radarwatch.data.roadsOf
import com.ambry.radarwatch.ui.MainActivity
import com.ambry.radarwatch.core.Banner
import com.ambry.radarwatch.core.cameraBanner
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The always-on part. While parked it only waits for the hardware motion sensor; once the car
 * moves it reads GPS every second and runs all detectors.
 */
class WatchService : LifecycleService() {
    private lateinit var settings: Settings
    private lateinit var db: CameraDb
    private lateinit var updater: CameraUpdater
    private lateinit var announcer: Announcer
    private lateinit var radio: RadioScanner
    private lateinit var monitor: WifiMonitor

    /** On a USB adapter, beside the connection of the built-in chip. */
    private lateinit var secondMonitor: WifiMonitor
    @Volatile private var secondReady = false
    @Volatile private var secondRetryAt = 0L
    private lateinit var dashcamStorage: DashcamStorage
    private lateinit var roadCamera: RoadCamera
    private lateinit var locations: LocationManager
    private lateinit var sensors: SensorManager
    private lateinit var wakeLock: PowerManager.WakeLock

    private val thread = HandlerThread("watch").apply { start() }
    private val worker = Handler(thread.looper)

    // Touched only on the worker thread.
    private val filter = FixFilter()
    private val engine = AlertEngine()
    private val section = SectionTracker()
    private val incidents = IncidentDetector()
    private lateinit var limits: RoadLimits
    private val speeding = SpeedingAlarm()
    private val trip = TripMeter()

    /** [loaded] for the map, each device once although more databases know it. */
    private var devices = emptyList<SpeedCamera>()

    /** The hotspot has just appeared or taken over: an old connection would stay silent for a minute. */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            worker.post { group?.reconnect() }
        }
    }
    private val roadAhead by lazy { RoadAhead(roadsOf(this)) }
    private val hidePrompt = HidePrompt()
    private val patrols = PatrolBoard()
    private var group: GroupFeed? = null
    private var groupCode = ""
    private var roadLimit: Int? = null
    private var loaded: List<SpeedCamera> = emptyList()
    private var loadedAt: Pair<Double, Double>? = null
    @Volatile private var lastFixAt = 0L
    @Volatile private var lastMovementAt = 0L
    private var gpsLostSaid = true

    /** Kept for a while after the last high reading, because around the limit the camera would keep starting and stopping. */
    private var warmUntil = 0L
    private var hotUntil = 0L

    /** Seen going faster than anyone walks since the last parking. */
    private var riding = false

    /** Where the car was going before it stopped, because a queue is mostly reported while standing in it. */
    private var lastBearing: Double? = null
    private var ridingSince = 0L
    private var capturing = false
    private var capturingSince = 0L
    private var wifiSeenAt = 0L
    private val appReports = ReportFilter()

    /** What the last report of an app about something has put on the map, by app and subject, until it can be placed better. */
    private val placedReports = HashMap<Pair<String, String>, Patrol>()
    private val waze by lazy { HiddenWaze(this) }
    private var lastSignAt = -SIGN_COOLDOWN_MS
    private var shownStatus: Any = ""
    private val transmitters = RadioTracker()
    private val hitsLogged = HashMap<String, Long>()
    private var shownAlert: ShownAlert? = null
    private var bannerCamera: SpeedCamera? = null
    private var lastIncidentAt = -INCIDENT_COOLDOWN_MS
    private var sensingImpacts = false
    private var dashcamProblem: String? = null
    private var bluetoothChecked = false

    @Volatile private var mode = Mode.OFF
    @Volatile private var lastFix: Fix? = null
    @Volatile private var cameraTypeGranted = false
    @Volatile private var microphoneTypeGranted = false
    private val updateLock = Mutex()
    private val countries by lazy { assets.open("countries.txt").bufferedReader().useLines { Countries(it) } }

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onLocation(location)
        override fun onProviderEnabled(provider: String) {
            if (mode == Mode.DRIVING) enterDriving(tr("poloha zapnuta", "location on")) else publish()
        }

        override fun onProviderDisabled(provider: String) {
            event(tr("Poloha je v telefonu vypnutá", "Location is off in the phone"))
            publish()
        }

        @Deprecated("Android below API 29 still calls it")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    /** Free ride on positions that other apps request while we are parked. */
    private val passiveListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (mode == Mode.PARKED && location.hasSpeed() && location.speed >= MOVING_MPS) enterDriving(tr("cizí poloha", "position of another app"))
        }

        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit

        @Deprecated("Android below API 29 still calls it")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val motionListener = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent) {
            worker.post { if (mode == Mode.PARKED) enterDriving(tr("pohybový senzor", "motion sensor")) }
        }
    }

    private val impactListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val (x, y, z) = event.values
            if (incidents.onAcceleration(sqrt((x * x + y * y + z * z).toDouble())) && riding) onIncident(tr("Náraz", "Impact"))
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** A charger or a car radio connecting usually means that a ride is about to start. */
    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            worker.post {
                when {
                    mode == Mode.OFF -> Unit
                    // The link itself makes this connection again and again, also at home.
                    intent.action == BluetoothDevice.ACTION_ACL_CONNECTED && isLinkedPhone(intent) -> Unit
                    intent.action == Intent.ACTION_POWER_DISCONNECTED -> updateScreen()
                    intent.action == Intent.ACTION_USER_UNLOCKED -> applyDetectors()
                    mode == Mode.PARKED -> enterDriving(tr("připojeno napájení nebo Bluetooth", "power or Bluetooth connected"))
                    else -> updateScreen()
                }
            }
        }
    }

    private fun isLinkedPhone(intent: Intent): Boolean =
        IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address == settings.linkAddress

    private val tick = object : Runnable {
        override fun run() {
            onTick()
            worker.postDelayed(this, TICK_MS)
        }
    }

    /** Keeps warning from an estimated position while GPS is silent. */
    private val bridge = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (mode == Mode.DRIVING && now - lastFixAt >= BRIDGE_AFTER_MS) {
                val guess = lastFix?.let { fix ->
                    val time = fix.timeMs + now - lastFixAt
                    roadAhead.continued(fix, time) ?: fix.continuedTo(time)
                }
                if (guess != null) watchCameras(guess)
                else if (lastFix != null && now - lastFixAt > Fix.MAX_OUTAGE_MS) {
                    // Nobody knows where the car is any more, so the screen must not keep saying what was ahead.
                    lastFix = null
                    publish()
                    tellGpsLost()
                }
            }
            worker.postDelayed(this, 1_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        DebugLog.open(this)
        settings = Settings(this)
        db = CameraDb.get(this)
        updater = CameraUpdater(this)
        announcer = Announcer(
            this, volume = { settings.volume },
            // The other phone has the car radio, the dash phone always speaks for itself.
            ownSpeaker = { settings.linkAddress.isNotEmpty() },
        ) { settings.sound }
        radio = RadioScanner(this) { maker, id, rssi -> worker.post { onRadioHit(maker, id, rssi, checked = true) } }
        monitor = WifiMonitor(
            RootOps::openWifiMonitor,
            onHit = { maker, mac, rssi -> worker.post { onRadioHit(maker, mac, rssi, checked = false) } },
            onUnsupported = { worker.post { settings.monitor = false; event(tr("Telefon neumí zachytávat veškerou Wi‑Fi", "This phone cannot capture all Wi‑Fi")) } },
            // As if it had just left a network: normal Wi-Fi gets a while to come back before the next try.
            onEnded = { worker.post { capturing = false; wifiSeenAt = SystemClock.elapsedRealtime() } },
        )
        secondMonitor = WifiMonitor(
            RootOps::openSecondMonitor,
            onHit = { maker, mac, rssi -> worker.post { onRadioHit(maker, mac, rssi, checked = false) } },
            onUnsupported = {},
            onEnded = { secondReady = false; secondRetryAt = SystemClock.elapsedRealtime() + SECOND_RETRY_MS },
            onReady = { secondReady = it },
        )
        limits = RoadLimits(roadsOf(this))
        dashcamStorage = DashcamStorage(this)
        roadCamera = RoadCamera(
            context = this,
            owner = this,
            storage = dashcamStorage,
            standing = ::standing,
            onSign = { worker.post(::onSign) },
            onDashcamState = { ds ->
                WatchState.flow.update {
                    it.copy(
                        dashcamRecording = ds.recording,
                        dashcamBufferSeconds = ds.bufferSeconds,
                        dashcamSavedCount = ds.savedCount,
                        dashcamSaving = ds.saving,
                        dashcamPreviewUnsupported = ds.previewUnsupported,
                        dashcamStalled = ds.stalled,
                    )
                }
            },
            onClipSaved = { name ->
                worker.post {
                    if (name != null) {
                        event(tr("Video uloženo: Filmy/RadarWatch/$name", "Video saved: Movies/RadarWatch/$name"))
                        announcer.say(Tone.SAVED)
                    } else {
                        event(tr("Video se neuložilo, buffer je prázdný nebo chybí místo", "Video not saved, the buffer is empty or storage is full"))
                    }
                }
            },
        )
        locations = getSystemService(LocationManager::class.java)
        sensors = getSystemService(SensorManager::class.java)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadarWatch:driving").apply { setReferenceCounted(false) }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, tr("Stav hlídání", "Watching status"), NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERT, tr("Výstrahy", "Warnings"), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // The announcer speaks instead.
            },
        )
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkCallback)
        ContextCompat.registerReceiver(
            this, carReceiver,
            IntentFilter(Intent.ACTION_POWER_CONNECTED).apply {
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_USER_UNLOCKED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    private fun onAppReport(report: Pair<String, String>) {
        val (app, text) = report
        if (mode != Mode.DRIVING) return
        val subject = app to reportSubject(text)
        if (!appReports.isNew(app, text, SystemClock.elapsedRealtime())) {
            // Told already, only its place gets better. The warning about that place comes by itself.
            if (appReports.closer) placeReport(text, subject, again = true)
            return
        }
        placedReports.remove(subject)
        event("$app: $text")
        if (!placeReport(text, subject, again = false)) return // Known from another source, which warns about it.
        val kind = reportedKind(text)
        warn(
            Banner(Banner.Slot.REPORT, text, app, kind), if (kind == CameraKind.PATROL) confirmPatrol() else null,
            distanceMeters = reportMeters(text)?.takeIf { it <= SPOKEN_METERS },
        )
    }

    /**
     * Puts what a navigation app reports on the map as well: the text says how far ahead it is. False when the driver is
     * being warned about it already, because the group, another app or the databases know it too. [again] moves what the
     * same report has put there from further away.
     */
    private fun placeReport(text: String, subject: Pair<String, String>, again: Boolean): Boolean {
        val meters = reportMeters(text)?.takeIf { it <= AlertEngine.AHEAD_METERS } ?: return true
        val fix = lastFix?.takeIf { SystemClock.elapsedRealtime() - lastFixAt <= REPORT_MAX_AGE_MS } ?: return true
        val (at, course) = roadAhead.placeAhead(fix, meters) ?: return true
        val now = System.currentTimeMillis()
        val movedId = placedReports.remove(subject)?.takeIf(patrols::remove)?.toCamera()?.id
        val lasting = lastingCamera(text)
        val patrol = Patrol(if (isPolice(text)) CameraKind.PATROL else CameraKind.REPORTED, at.lat, at.lon, now)
        // The start of a section or of a zone says nothing about a camera that stands there now.
        val known = WatchState.flow.value.ahead.map { it.camera }.find {
            it.id != movedId && (it.kind != CameraKind.SECTION || lasting == CameraKind.SECTION) && it.kind != CameraKind.ZONE && !it.kind.isTraffic &&
                (it.kind == CameraKind.PATROL) == (patrol.kind == CameraKind.PATROL) &&
                distanceMeters(it.lat, it.lon, at.lat, at.lon) < KNOWN_METERS
        }
        if (known != null) {
            if (known.kind == CameraKind.PATROL) patrols.add(patrol.copy(lat = known.lat, lon = known.lon), now) // It is still there.
            return false
        }
        // In the middle of a section it is the end that lies ahead, and what the driver marked as "Not there" stays away.
        if (lasting == CameraKind.SECTION && section.isInside) return false
        if (lasting != null && db.hiddenNear(at.lat, at.lon, KNOWN_METERS)) return false
        // Known, only not among the warnings: switched off, or measuring the other way.
        val stored = lasting != null && loaded.any {
            (it.kind == CameraKind.SECTION) == (lasting == CameraKind.SECTION) && it.kind != CameraKind.ZONE && distanceMeters(it.lat, it.lon, at.lat, at.lon) < KNOWN_METERS
        }
        if (stored) return true
        if (lasting != null && meters <= ReportFilter.STORE_METERS) {
            // Stays only in this phone, like the driver's own reports. "Not there" removes it.
            val camera = SpeedCamera(SOURCE_APP, now.toString(), lasting, at.lat, at.lon, travelDeg = course.roundToInt().mod(360))
            db.addReport(camera)
            loadedAt = null
            if (!again) engine.alreadyTold(fix, camera)
            event(tr("Zapamatováno z navigace: ${lasting.label()}", "Remembered from navigation: ${lasting.label()}"))
            return true
        }
        // Among the live reports it would pass for an ordinary camera.
        if (lasting == CameraKind.SECTION) return true
        if (patrols.add(patrol, now)) placedReports[subject] = patrol
        if (!again) engine.alreadyTold(fix, patrol.toCamera())
        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // Android demands startForeground() even from a service that stops right away.
        val foreground = goForeground()
        if (intent?.action == ACTION_STOP) {
            settings.watching = false
            if (settings.root) Thread { RootOps.setWatched(false) }.start()
        }
        val notifications = getSystemService(NotificationManager::class.java)
        if (foreground) notifications.cancel(ID_NOT_WATCHING) else if (settings.watching) notifications.notify(ID_NOT_WATCHING, notWatching())
        if (!foreground || !settings.watching) {
            stopSelf()
            return START_NOT_STICKY
        }
        running = this
        if (intent?.action == ACTION_HIDE) intent.getStringExtra(EXTRA_CAMERA)?.let { id -> worker.post { hide(id) } }
        perform(intent?.action)
        return START_STICKY
    }

    private fun perform(action: String?) {
        DashcamBufferPolicy.ALLOWED_BUFFER_MINUTES.find { saveAction(it) == action }?.let { minutes ->
            ContextCompat.getMainExecutor(this).execute { roadCamera.saveClip(minutes) }
        }
        CameraKind.TRAFFIC.find { trafficAction(it) == action }?.let { kind -> worker.post { reportTraffic(kind) } }
        when (action) {
            ACTION_REPORT -> worker.post(::report)
            ACTION_PATROL -> worker.post(::reportPatrol)
            ACTION_RESTORE -> worker.post(::restoreHidden)
            ACTION_UPDATE -> {
                lifecycleScope.launch { update(force = true) }
                AppUpdater.run(this, force = true)
            }
            ACTION_SAVE_DASHCAM -> ContextCompat.getMainExecutor(this).execute { roadCamera.saveClip() }
        }
        worker.post { if (mode == Mode.OFF) begin() else applyDetectors() }
    }

    /** Whether the settings ask for a camera or microphone that this service was started without. */
    private fun lacksSensors(): Boolean =
        ((settings.signs || settings.dashcam) && !cameraTypeGranted) ||
            (settings.dashcam && settings.dashcamAudio && !microphoneTypeGranted)

    override fun onDestroy() {
        running = null
        unregisterReceiver(carReceiver)
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback)
        // The worker must be finished first, or it could start GPS again behind our back.
        worker.removeCallbacksAndMessages(null)
        thread.quitSafely()
        thread.join(3_000)
        if (!thread.isAlive) finishTrip()
        group?.close()
        mode = Mode.OFF
        locations.removeUpdates(gpsListener)
        locations.removeUpdates(passiveListener)
        motionSensor()?.let { sensors.cancelTriggerSensor(motionListener, it) }
        sensors.unregisterListener(impactListener)
        radio.stop()
        monitor.stop()
        stopSecond()
        roadCamera.release()
        waze.run(false)
        announcer.release()
        wakeLock.release()
        WatchState.flow.update {
            WatchState(
                eventVersion = it.eventVersion + 1,
                cameraCount = it.cameraCount,
                camerasCheckedMs = it.camerasCheckedMs,
                hiddenCount = it.hiddenCount,
            )
        }
        super.onDestroy()
    }

    /** Camera and microphone are only allowed when started from the UI or by root, so fall back without them. */
    private fun goForeground(): Boolean {
        val notification = statusNotification()
        @SuppressLint("InlinedApi") // ServiceCompat ignores the type on older versions.
        val location = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if ((settings.signs || settings.dashcam) && granted(Manifest.permission.CAMERA)) {
            val microphone = settings.dashcam && settings.dashcamAudio && granted(Manifest.permission.RECORD_AUDIO)
            try {
                val type = when {
                    Build.VERSION.SDK_INT < 30 -> location
                    microphone -> location or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    else -> location or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                }
                ServiceCompat.startForeground(this, ID_STATUS, notification, type)
                cameraTypeGranted = true
                microphoneTypeGranted = microphone
                return true
            } catch (e: SecurityException) {
                Log.w(TAG, "Camera not allowed from the background: ${e.message}")
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Android refused a start with the camera: ${e.message}")
            }
        }
        cameraTypeGranted = false
        microphoneTypeGranted = false
        return try {
            ServiceCompat.startForeground(this, ID_STATUS, notification, location)
            true
        } catch (e: SecurityException) {
            Log.e(TAG, "Location permission missing", e)
            false
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Android refused a start from the background", e)
            false
        }
    }

    @SuppressLint("MissingPermission") // goForeground() has already failed without the location permission.
    private fun begin() {
        updater.seedIfEmpty()
        event(tr("Hlídání zapnuto", "Watching started"))
        locations.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 5_000, 0f, passiveListener, thread.looper)
        enterDriving("start")
        // The charger in the car has just turned the phone on.
        if (settings.screen == ScreenMode.DRIVE && plugged() && SystemClock.elapsedRealtime() < JUST_BOOTED_MS) lightUp()
        worker.postDelayed(tick, TICK_MS)
        worker.postDelayed(bridge, 1_000)
        lifecycleScope.launch { AppReportListener.reports.collect { worker.post { onAppReport(it) } } }
        lifecycleScope.launch {
            while (true) {
                update(force = false)
                AppUpdater.run(this@WatchService)
                LogUploader.run(this@WatchService)
                delay(UPDATE_CHECK_MS)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun enterDriving(reason: String) {
        mode = Mode.DRIVING
        val now = SystemClock.elapsedRealtime()
        // A false alarm (walking, plugging in at home) must end sooner than a stop at traffic lights.
        lastMovementAt = now - PARK_AFTER_MS + TRIAL_MS
        lastFixAt = now
        gpsLostSaid = true
        wakeLock.acquire(WAKELOCK_MS)
        locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000, 0f, gpsListener, thread.looper)
        Log.i(TAG, "Driving mode: $reason")
        applyDetectors()
        publish()
    }

    private fun finishTrip() {
        trip.finish()?.let { event(it.text()) }
    }

    private fun enterParked() {
        val sensor = motionSensor() ?: return // Without the sensor nothing could wake us, so keep GPS on.
        mode = Mode.PARKED
        // A car that GPS has not seen standing may be in a long tunnel, where the section goes on.
        if (standing()) section.reset()
        lastFix = null
        riding = false
        bluetoothChecked = false
        lastBearing = null
        locations.removeUpdates(gpsListener)
        sensors.requestTriggerSensor(motionListener, sensor)
        wakeLock.release()
        Log.i(TAG, "Parked mode")
        applyDetectors()
        publish()
        // The phone falls asleep soon and may have no internet until the next ride.
        AppUpdater.run(this)
        LogUploader.run(this, force = true)
    }

    private fun gpsEnabled(): Boolean = locations.isProviderEnabled(LocationManager.GPS_PROVIDER)

    private fun motionSensor(): Sensor? = sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)

    private fun onTick() {
        if (mode != Mode.DRIVING) return
        val now = SystemClock.elapsedRealtime()
        // Also on phones that never enter the parked mode.
        if (now - lastMovementAt > PARK_AFTER_MS) finishTrip()
        if (!gpsEnabled()) {
            // Nothing to watch, so let the phone sleep. The GPS listener reports when location comes back.
            applyDetectors()
            publish()
            wakeLock.release()
            return
        }
        wakeLock.acquire(WAKELOCK_MS)
        // A phone that the car has just turned on may search for its first position longer than that.
        val coldStart = lastFix == null && lastBearing == null && now < COLD_START_MS && plugged()
        if (now - lastMovementAt > PARK_AFTER_MS && !coldStart) {
            enterParked()
            return
        }
        applyDetectors()
    }

    /** Only once the position cannot even be estimated, because until then the cameras are still being watched. */
    private fun tellGpsLost() {
        if (gpsLostSaid || !gpsEnabled()) return
        gpsLostSaid = true
        event(tr("Ztracen signál GPS", "GPS signal lost"))
        warn(Banner(Banner.Slot.GPS, tr("Ztracen signál GPS", "GPS signal lost"), tr("Dokud se nevrátí, radary nehlídám", "Not watching cameras until it is back")))
    }

    /** Starts or stops the camera and radio detectors to match mode, settings and temperature. */
    private fun applyDetectors() {
        val driving = mode == Mode.DRIVING && gpsEnabled()
        val now = SystemClock.elapsedRealtime()
        if (Build.VERSION.SDK_INT >= 29) {
            val status = getSystemService(PowerManager::class.java).currentThermalStatus
            if (status >= PowerManager.THERMAL_STATUS_MODERATE) warmUntil = now + COOLING_MS
            if (status >= PowerManager.THERMAL_STATUS_SEVERE) hotUntil = now + COOLING_MS
        }
        // Sign reading goes first, Waze and the dashcam run as long as they can.
        val warm = now < warmUntil
        val hot = now < hotUntil
        // Text recognition is not available before the first unlock after a reboot.
        val unlocked = getSystemService(UserManager::class.java).isUserUnlocked
        val signsOn = driving && settings.signs && cameraTypeGranted && unlocked && !warm
        engine.warnMeters = settings.warnMeters
        joinGroup(if (mode == Mode.DRIVING) settings.group else "")
        val wazeOn = driving && unlocked && settings.display.wazeBeside && ScreenReportReader.isOn(this) && HiddenWaze.possible(settings.root)
        waze.run(wazeOn && riding && !hot, soon = wazeOn)
        val blocked = when {
            !driving || !settings.dashcam -> null
            !cameraTypeGranted -> tr("Dashcam nenahrává, otevřete aplikaci a povolte kameru", "Dashcam is not recording, open the app and allow the camera")
            hot -> tr("Dashcam nenahrává, telefon se přehřívá", "Dashcam is not recording, the phone is overheating")
            !dashcamStorage.hasSpace() -> tr("Dashcam nenahrává, v telefonu dochází místo", "Dashcam is not recording, the phone is running out of storage")
            else -> null
        }
        // The camera is being started again meanwhile, so this must not switch the dashcam off.
        val stalled = driving && settings.dashcam && WatchState.flow.value.dashcamStalled
        val problem = blocked ?: if (stalled) tr("Dashcam nenahrává, kamera neposílá obraz", "Dashcam is not recording, the camera sends no picture") else null
        if (problem != dashcamProblem) {
            dashcamProblem = problem
            if (problem != null) {
                event(problem)
                val level = settings.level(AlertType.DASHCAM)
                if (level != AlertLevel.OFF) {
                    val banner = Banner(Banner.Slot.PROBLEM, problem)
                    announcer.alert(banner.type, level)
                    show(banner)
                    notifyAlert(banner, null, lasting = true)
                }
            } else {
                getSystemService(NotificationManager::class.java).cancel(notificationId(Banner.Slot.PROBLEM))
            }
        }
        val dashcamOn = driving && settings.dashcam && blocked == null
        val jobs = CameraJobs(signsOn, dashcamOn, audio = dashcamOn && settings.dashcamAudio && microphoneTypeGranted)
        val dashcamMinutes = settings.dashcamMinutes
        senseImpacts(dashcamOn)
        val radioOn = driving && settings.radio
        if (radioOn && riding) checkBluetooth()
        // Only on a real ride, because the phone loses its normal Wi-Fi connection meanwhile.
        val network = getSystemService(ConnectivityManager::class.java).let { it.getNetworkCapabilities(it.activeNetwork) }
        val onWifi = wifiNetworks().isNotEmpty()
        val hotspotNear = LinkState.flow.value.connected && network?.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) != true
        // Counted from the last Wi-Fi: the hotspot may drop out for a moment in the middle of a ride.
        if (onWifi || hotspotNear) wifiSeenAt = now
        val captureOn = driving && riding && settings.radio && settings.root && settings.monitor
        val secondOn = captureOn && now >= secondRetryAt
        // With a second chip the built-in one never has to leave the hotspot.
        val monitorOn = captureOn && !secondReady &&
            mayCaptureWifi(
                capturing, onWifi, now - maxOf(ridingSince, wifiSeenAt), hotspotNear,
                linkedOverWifi = LinkCode.parse(settings.linkAddress) != null, capturedMs = now - capturingSince,
            )
        if (monitorOn && !capturing) capturingSince = now
        // The turn is over: normal Wi-Fi gets the same wait as after losing the hotspot.
        if (capturing && !monitorOn) wifiSeenAt = now
        capturing = monitorOn
        val rootEnabled = settings.root
        ContextCompat.getMainExecutor(this).execute {
            if (mode == Mode.OFF) return@execute
            roadCamera.configure(jobs, dashcamMinutes)
            if (radioOn) radio.start(asRoot = rootEnabled) else radio.stop()
            if (monitorOn) monitor.start() else monitor.stop()
            if (secondOn) secondMonitor.start() else stopSecond()
        }
        WatchState.flow.update { it.copy(signCameraOn = signsOn, internet = network?.label()) }
        updateScreen()
    }

    private fun stopSecond() {
        secondMonitor.stop()
        secondReady = false
    }

    /** Body cameras are heard almost only over Bluetooth. Once a ride root switches it on, or the driver learns that it is off. */
    private fun checkBluetooth() {
        if (bluetoothChecked || canHearBluetooth() || getSystemService(BluetoothManager::class.java)?.adapter == null) return
        bluetoothChecked = true
        if (!settings.root || !mayScanBluetooth()) return tellBluetoothDeaf()
        thread { RootOps.switchBluetoothOn() }
        worker.postDelayed(::tellBluetoothDeaf, BLUETOOTH_START_MS)
    }

    private fun tellBluetoothDeaf() {
        if (!riding || !settings.radio || canHearBluetooth()) return
        val title = tr("Tělové kamery přes Bluetooth neslyším", "Cannot hear body cameras over Bluetooth")
        val text = if (mayScanBluetooth()) {
            tr("Bluetooth je vypnutý", "Bluetooth is off")
        } else {
            tr("Povolte aplikaci zařízení v okolí", "Allow the app nearby devices")
        }
        event("$title. $text")
        if (settings.level(AlertType.RADIO) != AlertLevel.OFF) popUp(Banner(Banner.Slot.RADIO, title, text))
    }

    private fun updateScreen() {
        val now = SystemClock.elapsedRealtime()
        val lit = staysLit(mode == Mode.DRIVING, plugged(), riding, stoodMs = now - lastMovementAt, gpsSilentMs = now - lastFixAt)
        if (lit == WatchState.flow.value.staysLit) return
        WatchState.flow.update { it.copy(staysLit = lit) }
        // Setting off again after the screen went dark.
        if (lit && riding && settings.screen == ScreenMode.DRIVE) lightUp()
    }

    /** Only a fresh position proves it: without GPS, for example in a tunnel, the car may be moving. */
    private fun standing(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return lastFix != null && now - lastFixAt < STANDING_FIX_MS && now - lastMovementAt > STANDING_MS
    }

    private fun plugged(): Boolean =
        registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0 != 0

    /** Connected only while driving; the patrols of the last hour come with the connection. */
    private fun joinGroup(code: String) {
        if (code == groupCode) return
        groupCode = code
        group?.close()
        WatchState.flow.update { it.copy(groupOnline = false) }
        group = GroupCode.parse(code)?.let { parsed ->
            GroupFeed(
                parsed,
                onPatrol = { patrol -> worker.post { onPatrol(patrol) } },
                onOnline = { online -> worker.post { if (groupCode == code) WatchState.flow.update { it.copy(groupOnline = online) } } },
                onSent = { sent -> worker.post { event(if (sent) tr("Skupina o tom ví", "The group knows") else tr("Skupině se to nepodařilo poslat, chybí internet", "Could not tell the group, no internet")) } },
            )
        }
    }

    private fun onPatrol(patrol: Patrol) {
        if (patrols.add(patrol, System.currentTimeMillis())) event(tr("Skupina hlásí: ${patrol.kind.label()}", "Group reports: ${patrol.kind.label()}"))
    }

    private fun senseImpacts(on: Boolean) {
        if (on == sensingImpacts) return
        sensingImpacts = on
        if (!on) {
            sensors.unregisterListener(impactListener)
            return
        }
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) ?: return
        sensors.registerListener(impactListener, sensor, SensorManager.SENSOR_DELAY_GAME, worker)
    }

    private fun onIncident(what: String) {
        val now = SystemClock.elapsedRealtime()
        if (!sensingImpacts || now - lastIncidentAt < INCIDENT_COOLDOWN_MS) return
        lastIncidentAt = now
        event(tr("$what, ukládám video", "$what, saving video"))
        ContextCompat.getMainExecutor(this).execute { if (mode != Mode.OFF) roadCamera.onIncident() }
    }

    private fun onLocation(location: Location) {
        if (mode != Mode.DRIVING) return
        val fix = filter.accept(
            location.latitude, location.longitude, location.elapsedRealtimeNanos / 1_000_000,
            if (location.hasAccuracy()) location.accuracy.toDouble() else 0.0,
            if (location.hasSpeed()) location.speed.toDouble() else null,
            if (location.hasBearing()) location.bearing.toDouble() else null,
        ) ?: return
        val now = SystemClock.elapsedRealtime()
        lastFix = fix
        fix.bearing?.let { lastBearing = it }
        lastFixAt = now
        dashcamStorage.addTrackPoint(TrackPoint(System.currentTimeMillis(), fix.lat, fix.lon, fix.speedKph.roundToInt()))
        trip.onFix(fix)
        if (incidents.onSpeed(fix.speedMps, fix.timeMs)) onIncident(tr("Prudké brzdění", "Hard braking"))
        if (fix.speedMps >= MOVING_MPS) {
            lastMovementAt = now
            gpsLostSaid = false
            if (riding && !WatchState.flow.value.staysLit) updateScreen()
        }
        if (!riding && fix.speedMps >= RIDING_MPS) {
            riding = true
            ridingSince = now
            if (settings.screen == ScreenMode.DRIVE) lightUp()
            applyDetectors()
        }
        reloadIfMoved(fix)

        roadLimit = limits.onFix(fix)
        val change = section.onFix(fix, loaded)
        // Abroad only the section may know its limit.
        val limit = roadLimit ?: section.limitKph
        val tooFast = speeding.onFix(fix, limit, settings.speedingMargin)
        watchCameras(fix)
        when {
            // The gantry that ends one section may start the next.
            change == SectionEvent.Started || (change == SectionEvent.Ended && section.isInside) -> {
                event(tr("Začátek úsekového měření", "Average-speed section starts"))
                warn(Banner(Banner.Slot.SECTION, tr("Začátek úsekového měření", "Average-speed section starts"), tr("Měří se celá cesta do konce úseku", "Speed is measured all the way to its end"), CameraKind.SECTION, section.limitKph), prompt = R.raw.v_section_start)
            }
            change == SectionEvent.Ended -> {
                event(tr("Konec úseku", "Section ends"))
                warn(Banner(Banner.Slot.SECTION, tr("Konec úseku", "Section ends"), kind = CameraKind.SECTION), tone = Tone.SECTION_END, prompt = R.raw.v_section_end)
            }
        }
        if (tooFast) {
            warn(Banner(Banner.Slot.SPEEDING, tr("Zpomalte", "Slow down"), tr("Jedete ${Units.speed(fix.speedKph)} ${Units.speed}", "You go ${Units.speed(fix.speedKph)} ${Units.speed}"), limitKph = limit, urgent = true))
        }
    }

    private fun watchCameras(fix: Fix) {
        val known = loaded + patrols.cameras(System.currentTimeMillis())
        val unwanted = AlertType.entries.filter { settings.level(it) == AlertLevel.OFF }.mapNotNull { it.kind }
        // Too slow for a direction of its own, in a queue or at a red light, the car still faces the same cameras.
        val aimed = if (fix.bearing == null) fix.copy(bearing = lastBearing) else fix
        val ahead = engine.ahead(aimed, known.filter { it.kind !in unwanted }, roadAhead)
        engine.onFix(fix, ahead, covered = section::covers)?.let { alert(it, ahead) }
        publish(ahead, hidePrompt.onFix(ahead, fix.timeMs))
    }

    private fun reloadIfMoved(fix: Fix) {
        val center = loadedAt
        if (center != null && distanceMeters(center.first, center.second, fix.lat, fix.lon) < RELOAD_METERS) return
        loaded = db.near(fix.lat, fix.lon, LOAD_METERS)
        devices = oneForEachDevice(loaded)
        loadedAt = fix.lat to fix.lon
        // A new area may lie in a tile or country that has not been downloaded yet.
        lifecycleScope.launch { update(force = false) }
    }

    private fun alert(alert: CameraAlert, ahead: List<CameraAhead>) {
        val camera = alert.camera
        if (!camera.kind.isTraffic) trip.onWarning(camera)
        val distance = Units.distance(alert.distance)
        val text = tr("${camera.kind.label()} za $distance", "${camera.kind.label()} in $distance") + camera.limitKph?.let { ", limit ${Units.speed(it)}" }.orEmpty()
        bannerCamera = camera
        show(cameraBanner(camera.kind.label(), ahead.find { it.camera.id == camera.id } ?: CameraAhead(camera, alert.distance), lastFix?.speedKph ?: 0.0))
        if (settings.screen != ScreenMode.MANUAL) lightUp()
        val quiet = settings.quietAtLimit && camera.limitKph != null && !alert.speeding
        val urgent = !camera.kind.isTraffic && (alert.speeding || alert.stage == CameraAlert.Stage.NEAR)
        if (!quiet) announcer.camera(camera.kind, alert.distance, camera.limitKph, alert.speeding, settings.level(AlertType.of(camera.kind)), urgent)
        event(text) // After the voice, because the database may be busy with an update.
        if (MainActivity.visible) return // The notification would cover the sign that says the same.
        val hide = PendingIntent.getService(
            this, 3, intent(this, ACTION_HIDE).putExtra(EXTRA_CAMERA, camera.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        shownAlert = ShownAlert(camera, alert.distance, NotificationCompat.Action(0, tr("Není tu", "Not there"), hide))
        showAlert(alert.distance)
    }

    private class ShownAlert(val camera: SpeedCamera, val startMeters: Double, val hide: NotificationCompat.Action) {
        var note: AlertNote? = null
    }

    private fun showAlert(meters: Double) {
        val shown = shownAlert ?: return
        val note = alertNote(shown.camera.kind.label(), shown.camera, meters, shown.startMeters, lastFix?.speedKph ?: 0.0)
        if (note == shown.note) return
        shown.note = note
        val builder = alertBuilder(note.title, AlertType.of(shown.camera.kind)).setContentText(note.text).setProgress(100, note.progress, false).setOnlyAlertOnce(true).addAction(shown.hide)
        if (note.tooFast) builder.setColor(TOO_FAST_COLOR).setColorized(true)
        getSystemService(NotificationManager::class.java).notify(ID_ALERT, builder.build())
    }

    /** Counts down to the camera and takes the notification away once it is passed or the app itself shows it. */
    private fun followAlert(ahead: List<CameraAhead>) {
        followBanner(ahead)
        val shown = shownAlert ?: return
        val now = ahead.find { it.camera.id == shown.camera.id }
        if (now != null && !MainActivity.visible) return showAlert(now.distance)
        shownAlert = null
        getSystemService(NotificationManager::class.java).cancel(ID_ALERT)
    }

    private fun followBanner(ahead: List<CameraAhead>) {
        val shown = bannerCamera ?: return
        val now = ahead.find { it.camera.isSameDeviceAs(shown) } ?: return clear(Banner.Slot.CAMERA)
        val banner = cameraBanner(now.camera.kind.label(), now, lastFix?.speedKph ?: 0.0)
        WatchState.flow.update { state -> state.copy(banners = state.banners.map { if (it.slot == Banner.Slot.CAMERA) banner else it }) }
    }

    /** Puts the card on the screen of the app for a while. */
    private fun show(banner: Banner) {
        WatchState.flow.update { state -> state.copy(banners = state.banners.filter { it.slot != banner.slot } + banner) }
        worker.removeCallbacksAndMessages(banner.slot)
        HandlerCompat.postDelayed(worker, { clear(banner.slot) }, banner.slot, BANNER_MS)
    }

    private fun clear(slot: Banner.Slot) {
        if (slot == Banner.Slot.CAMERA) bannerCamera = null
        WatchState.flow.update { state -> state.copy(banners = state.banners.filter { it.slot != slot }) }
    }

    /** Tells the driver as loudly as they chose for this kind of news. */
    private fun warn(
        banner: Banner, action: NotificationCompat.Action? = null, tone: Tone = banner.type.tone, prompt: Int? = announcer.voice(banner.type),
        distanceMeters: Double? = null,
    ) {
        val level = settings.level(banner.type)
        if (level == AlertLevel.OFF) return
        announcer.alert(banner.type, level, tone, prompt, distanceMeters)
        popUp(banner, action)
    }

    /** A warning that must be seen: a card in the app, which comes to the front, and a notification until it does. */
    private fun popUp(banner: Banner, action: NotificationCompat.Action? = null) {
        show(banner)
        if (settings.screen != ScreenMode.MANUAL) lightUp()
        if (!MainActivity.visible) notifyAlert(banner, action)
    }

    private fun confirmPatrol() = NotificationCompat.Action(0, tr("Je tu hlídka", "Patrol is here"), serviceAction(5, ACTION_PATROL))

    /** Wakes the screen and brings the map up. The app keeps it on while driving. */
    private fun lightUp() {
        val power = getSystemService(PowerManager::class.java)
        if (power.isInteractive && MainActivity.visible) return
        @Suppress("DEPRECATION") // The replacement works only for activities, not for services.
        power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "RadarWatch:screen")
            .acquire(SCREEN_MS)
        if (MainActivity.visible) return
        if (canDrawOverlays(this)) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else if (settings.root) {
            thread { RootOps.openApp(this) }
        }
    }

    private fun onRadioHit(maker: String, id: String, rssi: Int?, checked: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (now - (hitsLogged[id] ?: -HIT_LOG_MS) >= HIT_LOG_MS) {
            if (hitsLogged.size > 200) hitsLogged.clear()
            hitsLogged[id] = now
            DebugLog.add("Heard $maker $id $rssi dBm, mode $mode, level ${settings.level(AlertType.RADIO)}")
        }
        if (mode != Mode.DRIVING) return
        val news = transmitters.onSighting(id, rssi, now, checked, maker) ?: return
        val police = RadioSignatures.isPolice(maker)
        val strength = rssi?.let { " $it dBm" }.orEmpty()
        val text = if (RadioSignatures.isServiceRadio(maker)) when (news) {
            RadioNews.CLOSE -> tr("Služební vysílačka $maker hned vedle", "$maker service radio right here")
            RadioNews.FOUND -> tr("V dosahu je služební vysílačka $maker", "$maker service radio in range")
        } else when (news) {
            RadioNews.CLOSE -> tr("Technika $maker vysílá hned vedle", "$maker equipment is transmitting right here")
            RadioNews.FOUND -> tr("V dosahu vysílá technika $maker", "$maker equipment is transmitting in range")
        }
        warn(Banner(Banner.Slot.RADIO, text, strength.trim(), if (police) CameraKind.PATROL else null), if (police) confirmPatrol() else null)
        // After the voice, because the database may be busy with an update.
        event(tr("Vysílač $maker v dosahu ($id$strength)", "$maker transmitter in range ($id$strength)"))
        if (police) markPatrolHere()
    }

    /** Only on the map of this phone. Telling the group stays up to the driver, who sees whose equipment it is. */
    private fun markPatrolHere() {
        val fix = lastFix?.takeIf { SystemClock.elapsedRealtime() - lastFixAt <= REPORT_MAX_AGE_MS } ?: return
        val patrol = Patrol(CameraKind.PATROL, fix.lat, fix.lon, System.currentTimeMillis())
        patrols.add(patrol, patrol.atMs)
        engine.alreadyTold(fix, patrol.toCamera())
    }

    private fun onSign() {
        val now = SystemClock.elapsedRealtime()
        if (mode != Mode.DRIVING || now - lastSignAt < SIGN_COOLDOWN_MS) return
        lastSignAt = now
        event(tr("Kamera přečetla ceduli měření rychlosti", "The camera read a speed check sign"))
        warn(Banner(Banner.Slot.SIGN, tr("Cedule měření rychlosti", "Speed check sign"), tr("Přečetla ji kamera telefonu", "Read by the camera of the phone"), CameraKind.ZONE))
    }

    private fun freshFix(): Fix? {
        val fix = lastFix?.takeIf { SystemClock.elapsedRealtime() - lastFixAt <= REPORT_MAX_AGE_MS }
        if (fix == null) event(tr("Místo nelze uložit, chybí poloha GPS", "The place cannot be saved, no GPS position"))
        return fix
    }

    /** Unlike [report], this one is over in an hour. */
    private fun reportPatrol() {
        radio.logNearby()
        val fix = freshFix() ?: return
        val patrol = Patrol(CameraKind.PATROL, fix.lat, fix.lon, System.currentTimeMillis())
        patrols.add(patrol, patrol.atMs)
        group?.send(patrol)
        event(tr("Hlídka uložena na hodinu", "Patrol saved for an hour"))
        announcer.say(Tone.SAVED)
    }

    private fun reportTraffic(kind: CameraKind) {
        val fix = freshFix() ?: return
        val report = Patrol(kind, fix.lat, fix.lon, System.currentTimeMillis(), travelDeg = (fix.bearing ?: lastBearing)?.roundToInt()?.mod(360))
        patrols.add(report, report.atMs)
        group?.send(report)
        event(tr("Uloženo: ${kind.label()}", "Saved: ${kind.label()}"))
        announcer.say(Tone.SAVED)
    }

    private fun report() {
        val fix = freshFix() ?: return
        db.addReport(
            SpeedCamera(
                "user", System.currentTimeMillis().toString(), CameraKind.REPORTED,
                fix.lat, fix.lon, travelDeg = fix.bearing?.roundToInt()?.rem(360),
            ),
        )
        loadedAt = null
        group?.let {
            val patrol = Patrol(CameraKind.REPORTED, fix.lat, fix.lon, System.currentTimeMillis())
            patrols.add(patrol, patrol.atMs) // So that its echo from the server is not news.
            it.send(patrol)
        }
        event(tr("Radar uložen", "Camera saved"))
        announcer.say(Tone.SAVED, R.raw.v_saved)
    }

    private fun hide(id: String) {
        val patrol = patrols.find(id)
        val camera = patrol?.toCamera() ?: loaded.find { it.id == id } ?: return
        if (patrol != null && patrol.kind.isTraffic) {
            val gone = patrol.copy(atMs = System.currentTimeMillis(), gone = true)
            patrols.add(gone, gone.atMs)
            group?.send(gone)
            hidePrompt.clear()
            getSystemService(NotificationManager::class.java).cancel(ID_ALERT)
            event(tr("Už neplatí: ${patrol.kind.label()}", "Over: ${patrol.kind.label()}"))
            lastFix?.let(::watchCameras)
            return
        }
        fun isHere(other: SpeedCamera) = distanceMeters(other.lat, other.lon, camera.lat, camera.lon) < HIDE_METERS
        // Both databases and the group may know the same device, so hide every record at that spot. A patrol that has
        // left takes only own reports with it, not a fixed camera that happens to stand there.
        loaded.filter { isHere(it) && (patrol == null || it.kind == CameraKind.REPORTED) }.forEach(db::hide)
        val now = System.currentTimeMillis()
        if (patrols.cameras(now).any { !it.kind.isTraffic && isHere(it) }) {
            val gone = Patrol(camera.kind, camera.lat, camera.lon, now, gone = true)
            patrols.add(gone, now)
            group?.send(gone)
        }
        loadedAt = null
        hidePrompt.clear()
        getSystemService(NotificationManager::class.java).cancel(ID_ALERT)
        event(if (patrol != null) tr("Hlídka odešla", "The patrol has left") else tr("Místo skryto, vrátit ho jde v nastavení", "Place hidden, you can bring it back in settings"))
        lastFix?.let {
            reloadIfMoved(it)
            watchCameras(it)
        }
    }

    private fun restoreHidden() {
        db.restoreHidden()
        loadedAt = null
        event(tr("Skrytá místa se zase hlásí", "Hidden places are reported again"))
    }

    private fun country(): String {
        val network = getSystemService(TelephonyManager::class.java).networkCountryIso.orEmpty().uppercase()
        val known = network.takeIf { it.length == 2 }
        val found = lastFix?.let { countries.at(it.lat, it.lon, known) } ?: known
        if (found != null && found != settings.country) settings.country = found
        return settings.country.ifEmpty { CameraUpdater.HOME_COUNTRY }
    }

    private suspend fun update(force: Boolean) = updateLock.withLock {
        val country = withContext(Dispatchers.IO) { country() }
        WatchState.flow.update { it.copy(legalWarning = legalWarning(country)) }
        if (getSystemService(ConnectivityManager::class.java).activeNetwork == null) {
            if (force) withContext(Dispatchers.IO) { event(tr("Databáze nelze aktualizovat, chybí internet", "The databases cannot be updated, no internet")) }
            withContext(Dispatchers.IO) { checkData(country) }
            return@withLock
        }
        WatchState.flow.update { it.copy(updating = true) }
        try {
            withContext(Dispatchers.IO) {
                val messages = updater.refresh(country, lastFix?.let { it.lat to it.lon }, force)
                messages.forEach(::event)
                val checkedMs = lastCheckMs()
                WatchState.flow.update { it.copy(camerasCheckedMs = checkedMs) }
                if (messages.isNotEmpty()) worker.post { loadedAt = null }
                checkData(country)
            }
        } finally {
            WatchState.flow.update { it.copy(updating = false) }
        }
    }

    /** Without any data for the area an empty road ahead must not look clear. */
    private fun checkData(country: String) {
        val fix = lastFix ?: return
        val noData = !updater.covers(country, fix.lat, fix.lon)
        if (noData == WatchState.flow.value.noData) return
        WatchState.flow.update { it.copy(noData = noData) }
        if (noData) worker.post {
            val title = tr("Pro tuhle oblast nemám radary", "No cameras stored for this area")
            event(title)
            warn(Banner(Banner.Slot.GPS, title, tr("Stáhnou se, až bude internet", "They download once online")), prompt = null)
        }
    }

    private fun lastCheckMs(): Long =
        updater.lastCheckMs(settings.country.ifEmpty { CameraUpdater.HOME_COUNTRY }, lastFix?.let { it.lat to it.lon })

    private fun event(text: String) {
        Log.i(TAG, text)
        DebugLog.add(text)
        db.log(System.currentTimeMillis(), text)
        val count = db.count()
        val checkedMs = lastCheckMs()
        val hidden = db.hiddenCount()
        WatchState.flow.update { it.copy(eventVersion = it.eventVersion + 1, cameraCount = count, camerasCheckedMs = checkedMs, hiddenCount = hidden) }
    }

    private fun publish(ahead: List<CameraAhead> = emptyList(), nearby: SpeedCamera? = null) {
        val fix = lastFix
        val live = patrols.cameras(System.currentTimeMillis())
        val around = if (fix == null) emptyList() else (if (live.isEmpty()) devices else oneForEachDevice(devices + live)).filter {
            distanceMeters(fix.lat, fix.lon, it.lat, it.lon) <= MAP_METERS
        }
        WatchState.flow.update {
            it.copy(
                mode = mode, fix = fix, ahead = ahead, around = around, nearby = nearby,
                gpsOff = !gpsEnabled(),
                inSection = section.isInside, sectionLimitKph = section.limitKph, roadLimitKph = roadLimit,
            )
        }
        followAlert(ahead)
        val status = statusText() to WatchState.flow.value.dashcamRecording
        if (status != shownStatus) {
            shownStatus = status
            getSystemService(NotificationManager::class.java).notify(ID_STATUS, statusNotification())
        }
    }

    private fun statusText(): String {
        val state = WatchState.flow.value
        val next = state.ahead.mostImportant(state.fix?.speedMps ?: 0.0)
        return when {
            state.gpsOff -> tr("Poloha je v telefonu vypnutá, radary nehlídám", "Location is off in the phone, not watching cameras")
            state.mode != Mode.DRIVING -> tr("Čekám na jízdu", "Waiting for a ride")
            state.fix == null -> tr("Hledám GPS", "Searching for GPS")
            // Rounded so that the notification is not redrawn every second.
            next != null -> Units.distance(next.distance, step = 100).let { tr("${next.camera.kind.label()} za $it", "${next.camera.kind.label()} in $it") }
            state.noData -> tr("Pro tuhle oblast nemám radary", "No cameras stored for this area")
            AlertType.someCamerasOff(settings::level) -> tr("Jízda, před vámi nic z toho, co máte zapnuté", "Driving, nothing you have switched on ahead")
            else -> tr("Jízda, žádný radar před vámi", "Driving, no camera ahead")
        }
    }

    private fun statusNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_radar)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, tr("Hlídka tady", "Patrol here"), serviceAction(5, ACTION_PATROL))
            .apply { // Android shows only three.
                if (WatchState.flow.value.dashcamRecording) addAction(0, tr("Uložit video", "Save video"), serviceAction(4, ACTION_SAVE_DASHCAM))
                else addAction(0, tr("Radar tady", "Camera here"), serviceAction(1, ACTION_REPORT))
            }
            .addAction(0, tr("Vypnout", "Turn off"), serviceAction(2, ACTION_STOP))
            .build()

    private fun notificationId(slot: Banner.Slot) = ID_BANNER + slot.ordinal

    private fun notifyAlert(banner: Banner, action: NotificationCompat.Action?, lasting: Boolean = false) {
        val text = listOf(banner.title, banner.text).filter { it.isNotEmpty() }.joinToString(". ")
        val builder = alertBuilder(text, banner.type).setStyle(NotificationCompat.BigTextStyle().bigText(text))
        if (lasting) builder.setTimeoutAfter(0)
        action?.let(builder::addAction)
        getSystemService(NotificationManager::class.java).notify(notificationId(banner.slot), builder.build())
    }

    private fun alertBuilder(title: String, type: AlertType): NotificationCompat.Builder =
        NotificationCompat.Builder(this, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_radar)
            .setLargeIcon(alertPicture(type))
            .setContentTitle(title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setTimeoutAfter(20_000)
            .setAutoCancel(true)
            .setContentIntent(openApp())

    /** Android refused the location, which happens after a restart or an update when it is allowed only while using the app. */
    private fun notWatching(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_radar)
            .setContentTitle(tr("Radary se nehlídají", "Not watching for cameras"))
            .setContentText(tr("Klepněte a otevřete aplikaci, hlídání se zapne", "Tap to open the app and watching starts"))
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()

    private fun serviceAction(code: Int, action: String): PendingIntent =
        PendingIntent.getService(this, code, intent(this, action), PendingIntent.FLAG_IMMUTABLE)

    private fun openApp(): PendingIntent =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val ACTION_STOP = "stop"
        private const val HIT_LOG_MS = 5_000L
        const val ACTION_REPORT = "report"
        const val ACTION_PATROL = "patrol"
        const val ACTION_RESTORE = "restore"
        const val ACTION_UPDATE = "update"
        const val ACTION_SAVE_DASHCAM = "save_dashcam"
        private const val ACTION_HIDE = "hide"
        private const val EXTRA_CAMERA = "camera"
        private const val SOURCE_APP = "app"
        private const val TAG = "RadarWatch"
        private const val CHANNEL_STATUS = "status"
        private const val CHANNEL_ALERT = "alert"
        private const val ID_STATUS = 1
        private const val ID_ALERT = 2
        private const val ID_NOT_WATCHING = 6
        private const val ID_BANNER = 20
        private const val TOO_FAST_COLOR = 0xFFC8102E.toInt()

        private const val MOVING_MPS = 3f
        private const val RIDING_MPS = 5.0
        private const val BRIDGE_AFTER_MS = 1_800L
        private const val TICK_MS = 10_000L
        private const val TRIAL_MS = 120_000L
        private const val PARK_AFTER_MS = 5 * 60_000L
        private const val COLD_START_MS = 15 * 60_000L
        private const val COOLING_MS = 120_000L
        private const val STANDING_MS = 5_000L
        private const val STANDING_FIX_MS = 3_000L
        private const val WAKELOCK_MS = 60_000L
        private const val UPDATE_CHECK_MS = 5 * 60_000L
        private const val LOAD_METERS = 30_000.0
        private const val RELOAD_METERS = 10_000.0
        private const val HIDE_METERS = 60.0
        private const val REPORT_MAX_AGE_MS = 15_000L
        private const val SIGN_COOLDOWN_MS = 60_000L
        private const val SCREEN_MS = 15_000L
        private const val BANNER_MS = 8_000L
        private const val SECOND_RETRY_MS = 60_000L
        private const val BLUETOOTH_START_MS = 10_000L
        private const val JUST_BOOTED_MS = 5 * 60_000L
        const val MAP_METERS = 10_000.0
        private const val INCIDENT_COOLDOWN_MS = 60_000L
        private const val KNOWN_METERS = 200.0

        /** The longest recorded distance is 1000 m. */
        private const val SPOKEN_METERS = 1_200.0

        /** Reports trouble in traffic at the place of the car. */
        fun trafficAction(kind: CameraKind): String = "traffic_${kind.name}"

        /** Saves only the last [minutes] instead of the whole buffer. */
        fun saveAction(minutes: Int): String = "$ACTION_SAVE_DASHCAM$minutes"

        fun intent(context: Context, action: String? = null): Intent =
            Intent(context, WatchService::class.java).setAction(action)

        @Volatile private var running: WatchService? = null

        /**
         * Applies changed settings and [action] on behalf of the linked phone. A running service is asked
         * directly, because a new start from the background would take the camera away from it. Blocks.
         */
        fun command(context: Context, settings: Settings, action: String?): Boolean {
            val service = running
            if (service != null && !(settings.root && service.lacksSensors())) {
                service.perform(action)
                return true
            }
            if (settings.root) return RootOps.startWatching(context, action)
            return try {
                start(context, action)
                true
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Android refused a start from the background", e)
                false
            }
        }

        /** The driver says that there is no camera. Works only while watching, otherwise there is none to hide. */
        fun hide(cameraId: String) {
            running?.let { service -> service.worker.post { service.hide(cameraId) } }
        }

        /** Places in the database were changed by somebody else than the service. */
        fun reload() {
            running?.let { service -> service.worker.post { service.loadedAt = null } }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WatchService::class.java))
        }

        fun start(context: Context, action: String? = null) {
            ContextCompat.startForegroundService(context, intent(context, action))
        }
    }
}

private fun NetworkCapabilities.label(): String? = when {
    !hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> null
    hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> tr("Wi‑Fi nebo hotspot", "Wi‑Fi or hotspot")
    hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
    hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> tr("mobilní data", "mobile data")
    else -> tr("připojeno", "connected")
}

fun CameraKind.label(): String = when (this) {
    CameraKind.SPOT -> tr("Radar", "Speed camera")
    CameraKind.SIGNAL -> tr("Kamera na semaforu", "Red-light camera")
    CameraKind.SECTION -> tr("Úsekové měření", "Average-speed section")
    CameraKind.VARIABLE -> tr("Radar s proměnným limitem", "Camera with a variable limit")
    CameraKind.ZONE -> tr("Měřený úsek", "Speed check zone")
    CameraKind.REPORTED -> tr("Nahlášený radar", "Reported camera")
    CameraKind.PATROL -> tr("Policejní hlídka", "Police patrol")
    CameraKind.ACCIDENT -> tr("Nehoda", "Accident")
    CameraKind.HAZARD -> tr("Překážka na silnici", "Hazard on the road")
    CameraKind.JAM -> tr("Kolona", "Traffic jam")
    CameraKind.WORKS -> tr("Práce na silnici", "Road works")
    CameraKind.CLOSED -> tr("Uzavírka", "Road closed")
}
