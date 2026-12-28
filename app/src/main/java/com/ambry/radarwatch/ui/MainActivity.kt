package com.ambry.radarwatch.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.app.KeyguardManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
import android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
import android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION
import android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
import android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
import android.provider.Settings.ACTION_WIFI_SETTINGS
import android.provider.Settings.Panel
import android.provider.Settings.canDrawOverlays
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ambry.radarwatch.core.Backup
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.Display
import com.ambry.radarwatch.core.GroupCode
import com.ambry.radarwatch.core.LinkCode
import com.ambry.radarwatch.core.Options
import com.ambry.radarwatch.core.ScreenMode
import com.ambry.radarwatch.core.Turn
import com.ambry.radarwatch.core.tr
import com.ambry.radarwatch.data.CameraDb
import com.ambry.radarwatch.data.Settings
import com.ambry.radarwatch.core.OncePerDrive
import com.ambry.radarwatch.service.Mode
import com.ambry.radarwatch.service.Announcer
import com.ambry.radarwatch.service.AppUpdater
import com.ambry.radarwatch.service.HiddenWaze
import com.ambry.radarwatch.service.DebugLog
import com.ambry.radarwatch.service.LinkService
import com.ambry.radarwatch.service.LinkState
import com.ambry.radarwatch.service.LogUploader
import com.ambry.radarwatch.service.READS_OTHER_APPS
import com.ambry.radarwatch.service.RootOps
import com.ambry.radarwatch.service.ScreenReportReader
import com.ambry.radarwatch.service.WatchService
import com.ambry.radarwatch.service.WatchState
import com.ambry.radarwatch.service.mayScanBluetooth
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException

fun readOptions(context: Context, settings: Settings) = Options(
    watching = settings.watching,
    sound = settings.sound,
    warnMeters = settings.warnMeters,
    speedingMargin = settings.speedingMargin,
    screen = settings.screen,
    radio = settings.radio,
    signs = settings.signs,
    dashcam = settings.dashcam,
    dashcamMinutes = DashcamBufferPolicy.sanitizeBufferMinutes(settings.dashcamMinutes),
    dashcamAudio = settings.dashcamAudio,
    dashcamPreview = settings.dashcamPreview,
    root = settings.root,
    monitor = settings.monitor,
    backgroundLocation = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED,
    volume = settings.volume,
    quietAtLimit = settings.quietAtLimit,
    levels = settings.levels,
    group = settings.group,
    appReports = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context),
)

class MainActivity : ComponentActivity() {
    private enum class CameraTarget { SIGNS, DASHCAM }

    private lateinit var settings: Settings
    private var options by mutableStateOf(Options())
    private var display by mutableStateOf(Display())
    private var message by mutableStateOf<String?>(null)
    private var readsScreens by mutableStateOf(false)
    private var rootBusy by mutableStateOf(false)
    private var linked by mutableStateOf(false)
    private var controller by mutableStateOf(false)
    private var linkAsController = false

    /** Not null while the user is linking the phones: whether this one is to control. */
    private var linkDialog by mutableStateOf<Boolean?>(null)

    /** Address and name; not null while the user is choosing the other phone. */
    private var pairedPhones by mutableStateOf<List<Pair<String, String>>?>(null)

    private val linkPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { showPairedPhones() }

    /** Without them the link works, only the dash phone has to be woken up to the hotspot by hand. */
    private val beaconPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { LinkService.restart(this) }
    private var pendingCameraTarget: CameraTarget? = null
    private val setOff = OncePerDrive()
    private val sampler = lazy { Announcer(this, volume = { settings.volume }) { settings.sound } }
    private val sample by sampler

    private val watchPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            startWatching()
        } else {
            message = tr("Bez přesné polohy nejde radary hlídat. Povolte ji v nastavení aplikace.", "Cameras cannot be watched without the precise location. Allow it in the app settings.")
        }
    }

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val target = pendingCameraTarget
        pendingCameraTarget = null
        if (allowed) {
            when (target) {
                CameraTarget.SIGNS -> setSigns(true)
                CameraTarget.DASHCAM -> setDashcam(true)
                null -> Unit
            }
        } else {
            message = when (target) {
                CameraTarget.DASHCAM -> tr("Palubní kamera potřebuje přístup ke kameře.", "The dashcam needs access to the camera.")
                else -> tr("Čtení cedulí potřebuje přístup ke kameře.", "Reading signs needs access to the camera.")
            }
        }
    }

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) setDashcamAudio(true) else message = tr("Nahrávání zvuku potřebuje přístup k mikrofonu.", "Recording sound needs access to the microphone.")
    }

    /** Even without the permission the search works over Wi-Fi. */
    private val nearbyPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        change { radio = true }
        if (!allowed) message = tr("Bez povolení zařízení v okolí hledám jen přes Wi‑Fi, tělové kamery většinou neuslyším.", "Without the nearby devices permission I search only over Wi‑Fi and will miss most body cameras.")
    }

    private val backupTarget = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) lifecycleScope.launch { message = withContext(Dispatchers.IO) { writeBackup(uri) } }
    }

    private val backupSource = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch { message = withContext(Dispatchers.IO) { readBackup(uri) } }
    }

    private val logTarget = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) lifecycleScope.launch { message = withContext(Dispatchers.IO) { writeLog(uri) } }
    }

    /** The controlling phone shows what the dash phone heard. */
    private fun logDir(): File = if (settings.controller && settings.linkAddress.isNotEmpty()) DebugLog.receivedDir(this) else DebugLog.ownDir(this)

    private fun writeLog(uri: Uri): String = try {
        val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open $uri")
        out.use { target ->
            for (file in DebugLog.files(logDir())) {
                target.write("=== ${file.name}\n".toByteArray())
                file.inputStream().use { it.copyTo(target) }
            }
        }
        tr("Záznam uložen.", "The log was saved.")
    } catch (e: IOException) {
        Log.w(TAG, "Log not written", e)
        tr("Záznam se nepodařilo uložit.", "The log could not be saved.")
    }

    private fun writeBackup(uri: Uri): String = try {
        val backup = CameraDb.get(this).backup()
        val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open $uri")
        out.use { it.write(backup.encode().toByteArray()) }
        tr("Záloha uložena: vlastních radarů ${backup.reports.size}, skrytých míst ${backup.hidden.size}.", "Backup saved. Own cameras: ${backup.reports.size}, hidden places: ${backup.hidden.size}.")
    } catch (e: IOException) {
        Log.w(TAG, "Backup not written", e)
        tr("Zálohu se nepodařilo uložit.", "The backup could not be saved.")
    }

    private fun readBackup(uri: Uri): String = try {
        val source = contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")
        val bytes = source.use { input ->
            val all = ByteArrayOutputStream()
            val part = ByteArray(8_192)
            while (all.size() <= Backup.MAX_BYTES) {
                val read = input.read(part)
                if (read < 0) break
                all.write(part, 0, read)
            }
            all.toByteArray()
        }
        if (bytes.size > Backup.MAX_BYTES) throw JSONException("The file is too big for a backup")
        val backup = Backup.decode(String(bytes))
        val db = CameraDb.get(this)
        db.restore(backup)
        val hidden = db.hiddenCount()
        WatchState.flow.update { it.copy(hiddenCount = hidden) }
        WatchService.reload()
        tr("Záloha načtena: vlastních radarů ${backup.reports.size}, skrytých míst ${backup.hidden.size}.", "Backup loaded. Own cameras: ${backup.reports.size}, hidden places: ${backup.hidden.size}.")
    } catch (e: IOException) {
        Log.w(TAG, "Backup not read", e)
        tr("Soubor se nepodařilo přečíst.", "The file could not be read.")
    } catch (e: JSONException) {
        Log.w(TAG, "Not a backup", e)
        tr("Tohle není platná záloha Radar Watch.", "This is not a valid Radar Watch backup.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        settings = Settings(this)
        // The end of a drive must not be missed while the screen is dark.
        lifecycleScope.launch { WatchState.flow.collect { if (it.mode != Mode.DRIVING) setOff.onState(false, 0.0) } }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                WatchState.flow.collect { state ->
                    if (display.wazeBeside && readsScreens && HiddenWaze.possibleBeside() && !HiddenWaze.possible(settings.root) && setOff.onState(state.mode == Mode.DRIVING, state.fix?.speedMps ?: 0.0)) openWaze()
                }
            }
        }
        val db = CameraDb.get(this)
        refresh()
        if (savedInstanceState == null) obey(intent)
        val version = AppUpdater.installedVersion(this)
        setContent {
            val update by AppUpdater.flow.collectAsStateWithLifecycle()
            val link by LinkState.flow.collectAsStateWithLifecycle()
            // It lies over the map. Only time in front counts, so it can still be read after a visit to Android settings.
            LaunchedEffect(message) {
                if (message != null) repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    delay(20_000)
                    message = null
                }
            }
            WatchScreen(
                options = if (controller) link.options else options,
                display = display,
                message = message ?: link.message.takeIf { controller },
                rootBusy = rootBusy,
                sources = if (READS_OTHER_APPS) LiveSources(options.appReports, readsScreens) else null,
                link = LinkView(linked, controller, link.connected, link.version, LinkCode.parse(settings.linkAddress)?.text, link.download),
                version = version,
                update = update,
                loadEvents = { if (controller) LinkState.flow.value.events else withContext(Dispatchers.IO) { db.recentEvents(30) } },
                actions = if (controller) remoteActions else localActions,
                phone = phoneActions,
            )
            linkDialog?.let { asController ->
                LinkDialog(
                    asController, onCode = { linkDialog = null; askForLinkPermissions(asController); linkWith(it) },
                    useBluetooth = { linkDialog = null; pairOverBluetooth() },
                ) { linkDialog = null }
            }
            pairedPhones?.let { phones ->
                PhonePicker(phones, onPick = ::linkWith, openBluetooth = { startActivity(Intent(ACTION_BLUETOOTH_SETTINGS)) }) { pairedPhones = null }
            }
        }
    }

    private val phoneActions = PhoneActions(
        setDisplay = {
            val language = display.language
            settings.display = it
            // The texts are not observed, so the whole screen is built again.
            if (it.language != language) recreate() else refresh()
        },
        checkUpdate = { AppUpdater.run(this, force = true) },
        installUpdate = ::installUpdate,
        setAppReports = ::setAppReports,
        setScreenReports = ::setScreenReports,
        shareGroup = ::shareGroup,
        pasteGroup = ::pasteGroup,
        saveBackup = { backupTarget.launch("radar-watch-${LocalDate.now()}.json") },
        loadBackup = { backupSource.launch(arrayOf("*/*")) },
        saveLog = { logTarget.launch("radar-watch-log-${LocalDate.now()}.txt") },
        loadLog = { withContext(Dispatchers.IO) { DebugLog.tail(logDir(), 150) } },
        sendsLog = { LogUploader.hasToken(this) },
        setLogKey = { LogUploader.setToken(this, it) },
        receivesClips = { settings.receiveClips },
        setReceiveClips = { settings.receiveClips = it },
    )

    /** The tile asks for watching this way when Android would not let it start the service itself. */
    private fun obey(intent: Intent) {
        // Reopening from recent apps repeats the old intent.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.component?.className == TURN_ON && !settings.watching && !settings.controller) toggleWatching()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        obey(intent)
    }

    private fun shareGroup(code: String) {
        val text = tr("Hlídky v Radar Watch: zkopíruj tuhle zprávu a v aplikaci dej Nastavení, Živé hlídky, Vložit zkopírovaný kód.\n$code", "Patrols in Radar Watch: copy this message and in the app choose Settings, Live patrols, Paste a copied code.\n$code")
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
    }

    private fun pasteGroup() {
        val copied = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
        val code = copied?.let { GroupCode.parse(it.toString()) }
        message = if (code == null) tr("Ve schránce není kód skupiny. Zkopírujte celou zprávu, ve které přišel.", "There is no group code in the clipboard. Copy the whole message it came in.") else null
        if (code != null) (if (controller) remoteActions else localActions).setGroup(code.text)
    }

    private fun installUpdate() {
        message = null
        if (!settings.root && !packageManager.canRequestPackageInstalls()) {
            message = tr("Povolte aplikaci instalovat aktualizace, vraťte se a klepněte na instalaci znovu.", "Allow the app to install updates, come back and tap install again.")
            startActivity(Intent(ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
            return
        }
        AppUpdater.installNow(this)
    }

    private val localActions = Actions(
        toggleWatching = ::toggleWatching,
        report = { WatchService.start(this, WatchService.ACTION_REPORT) },
        reportPatrol = { WatchService.start(this, WatchService.ACTION_PATROL) },
        hide = WatchService::hide,
        restoreHidden = { WatchService.start(this, WatchService.ACTION_RESTORE) },
        setGroup = { change { group = it } },
        update = { WatchService.start(this, WatchService.ACTION_UPDATE) },
        setSound = { change { sound = it } },
        setVolume = { change { volume = it } },
        setQuietAtLimit = { change { quietAtLimit = it } },
        setLevel = { type, level ->
            change { setLevel(type, level) }
            sample.alert(type, level) // So that the driver knows the sound.
        },
        reportTraffic = { WatchService.start(this, WatchService.trafficAction(it)) },
        setWarnMeters = { change { warnMeters = it } },
        setSpeedingMargin = { change { speedingMargin = it } },
        setScreen = ::setScreen,
        setRadio = ::setRadio,
        setSigns = ::setSigns,
        setDashcam = ::setDashcam,
        setDashcamAudio = ::setDashcamAudio,
        setDashcamMinutes = { change { dashcamMinutes = DashcamBufferPolicy.sanitizeBufferMinutes(it) } },
        setDashcamPreview = { change { dashcamPreview = it } },
        saveDashcamClip = { WatchService.start(this, it?.let(WatchService::saveAction) ?: WatchService.ACTION_SAVE_DASHCAM) },
        setRoot = ::setRoot,
        setMonitor = { change { monitor = it } },
        switchLocationOn = ::switchLocationOn,
        openWifi = {
            startActivity(Intent(if (Build.VERSION.SDK_INT >= 29) Panel.ACTION_WIFI else ACTION_WIFI_SETTINGS))
        },
        openAppSettings = {
            startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        },
        link = ::startLinking,
        unlink = ::unlink,
    )

    /** The same screen, but every change goes to the dash phone and comes back with its next state. */
    private val remoteActions = Actions(
        toggleWatching = { LinkService.send("watching", !LinkState.flow.value.options.watching) },
        report = { LinkService.send("do", WatchService.ACTION_REPORT) },
        reportPatrol = { LinkService.send("do", WatchService.ACTION_PATROL) },
        hide = { LinkService.send("hide", it) },
        restoreHidden = { LinkService.send("do", WatchService.ACTION_RESTORE) },
        setGroup = { LinkService.send("group", it) },
        update = { LinkService.send("do", WatchService.ACTION_UPDATE) },
        setSound = { LinkService.send("sound", it.name) },
        setVolume = { LinkService.send("volume", it) },
        setQuietAtLimit = { LinkService.send("quiet", it) },
        setLevel = { type, level -> LinkService.send("alert", "${type.name}:${level.name}") },
        reportTraffic = { LinkService.send("do", WatchService.trafficAction(it)) },
        setWarnMeters = { LinkService.send("warn", it) },
        setSpeedingMargin = { LinkService.send("speeding", it) },
        setScreen = { LinkService.send("screen", it.name) },
        setRadio = { LinkService.send("radio", it) },
        setSigns = { LinkService.send("signs", it) },
        setDashcam = { LinkService.send("dashcam", it) },
        setDashcamAudio = { LinkService.send("audio", it) },
        setDashcamMinutes = { LinkService.send("minutes", it) },
        setDashcamPreview = {},
        saveDashcamClip = { LinkService.send("do", it?.let(WatchService::saveAction) ?: WatchService.ACTION_SAVE_DASHCAM) },
        setRoot = { onlyOnDash() },
        setMonitor = { LinkService.send("monitor", it) },
        switchLocationOn = { LinkService.send("location", true) },
        openWifi = ::onlyOnDash,
        openAppSettings = ::onlyOnDash,
        link = ::startLinking,
        unlink = ::unlink,
    )

    private fun onlyOnDash() {
        Toast.makeText(this, tr("Tohle jde nastavit jen přímo v dash telefonu.", "This can be set only directly in the dash phone."), Toast.LENGTH_LONG).show()
    }

    private fun change(edit: Settings.() -> Unit) {
        settings.edit()
        refresh()
        reapply()
    }

    private fun setScreen(mode: ScreenMode) {
        message = null
        change { screen = mode }
        if (mode != ScreenMode.MANUAL && !settings.root && !canDrawOverlays(this)) {
            message = tr("Aby se aplikace mohla sama otevřít, povolte jí zobrazení přes ostatní aplikace.", "Allow the app to display over other apps so that it can open by itself.")
            startActivity(Intent(ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", packageName, null)))
        }
    }

    private fun startLinking(asController: Boolean) {
        message = null
        linkAsController = asController
        linkDialog = asController
    }

    private fun askForLinkPermissions(asController: Boolean) {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(if (asController) Manifest.permission.BLUETOOTH_SCAN else Manifest.permission.BLUETOOTH_ADVERTISE)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filterNot(::granted)
        if (needed.isNotEmpty()) beaconPermissions.launch(needed.toTypedArray())
    }

    private fun pairOverBluetooth() {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filterNot(::granted)
        if (needed.isEmpty()) showPairedPhones() else linkPermissions.launch(needed.toTypedArray())
    }

    private fun showPairedPhones() {
        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            message = tr("Propojení telefonů potřebuje přístup k Bluetooth.", "Linking phones needs access to Bluetooth.")
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        @SuppressLint("MissingPermission") // Checked above.
        val paired = adapter?.bondedDevices.orEmpty().map { it.address to (it.name ?: it.address) }
        pairedPhones = paired
    }

    private fun linkWith(address: String) {
        pairedPhones = null
        if (linkAsController && settings.watching) toggleWatching()
        settings.controller = linkAsController
        settings.linkAddress = address
        refresh()
        LinkService.start(this)
    }

    private fun unlink() {
        settings.linkAddress = ""
        val controlled = settings.controller
        settings.controller = false
        LinkService.stop(this)
        if (controlled) WatchState.flow.value = WatchState()
        refresh()
        reapply()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        refresh()
        AppUpdater.run(this)
        LogUploader.run(this)
        if (linked) LinkService.start(this)
        if (controller) return
        // Also brings back a service that was killed, and lets it use the camera again.
        if (settings.watching && granted(Manifest.permission.ACCESS_FINE_LOCATION)) WatchService.start(this)
    }

    /** Waze gives its warnings only on the screen, so it has to be seen. */
    private fun openWaze() {
        if (isInMultiWindowMode || getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        val waze = packageManager.getLaunchIntentForPackage(HiddenWaze.PACKAGE) ?: return
        startActivity(waze.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
    }

    override fun onDestroy() {
        if (sampler.isInitialized()) sample.release()
        super.onDestroy()
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    private fun refresh() {
        options = readOptions(this, settings)
        display = settings.display
        readsScreens = ScreenReportReader.isOn(this)
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (display.fullScreen) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
        requestedOrientation = when (display.turn) {
            Turn.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            Turn.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            Turn.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        linked = settings.linkAddress.isNotEmpty()
        controller = settings.controller
        // Without this the lock screen would cover the map that the service brings up.
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(settings.screen != ScreenMode.MANUAL)
    }

    private fun toggleWatching() {
        message = null
        if (settings.watching) {
            WatchService.start(this, WatchService.ACTION_STOP)
            settings.watching = false
            refresh()
            return
        }
        val needed = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 31) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filterNot(::granted)
        if (needed.isEmpty()) startWatching() else watchPermissions.launch(needed.toTypedArray())
    }

    private fun startWatching() {
        settings.watching = true
        WatchService.start(this)
        if (settings.root) lifecycleScope.launch(Dispatchers.IO) { RootOps.setWatched(true) }
        refresh()
    }

    private fun setRadio(on: Boolean) {
        message = null
        if (on && !mayScanBluetooth()) nearbyPermission.launch(Manifest.permission.BLUETOOTH_SCAN) else change { radio = on }
    }

    private fun setSigns(on: Boolean) {
        message = null
        if (on && !granted(Manifest.permission.CAMERA)) {
            pendingCameraTarget = CameraTarget.SIGNS
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        settings.signs = on
        refresh()
        reapply()
    }

    private fun setDashcam(on: Boolean) {
        message = null
        if (on && !granted(Manifest.permission.CAMERA)) {
            pendingCameraTarget = CameraTarget.DASHCAM
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        settings.dashcam = on
        refresh()
        reapply()
    }

    private fun setDashcamAudio(on: Boolean) {
        message = null
        if (on && !granted(Manifest.permission.RECORD_AUDIO)) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        settings.dashcamAudio = on
        refresh()
        reapply()
    }

    private fun setRoot(on: Boolean) {
        message = null
        rootBusy = true
        lifecycleScope.launch {
            val done = withContext(Dispatchers.IO) {
                val ok = if (on) RootOps.enable(this@MainActivity) else RootOps.disable(this@MainActivity)
                if (ok && on && !settings.watching) RootOps.setWatched(false)
                ok
            }
            if (done) settings.root = on else message = tr("Root přístup se nepodařilo získat. Povolte aplikaci v Magisku.", "Could not get root access. Allow the app in Magisk.")
            rootBusy = false
            refresh()
            reapply()
        }
    }

    private fun setAppReports(on: Boolean) {
        lifecycleScope.launch {
            val done = settings.root && withContext(Dispatchers.IO) { RootOps.allowAppReports(this@MainActivity, on) }
            if (!done) startActivity(Intent(ACTION_NOTIFICATION_LISTENER_SETTINGS))
            refresh()
        }
    }

    private fun setScreenReports(on: Boolean) {
        message = null
        lifecycleScope.launch {
            val done = settings.root && withContext(Dispatchers.IO) { RootOps.allowScreenReports(this@MainActivity, on) }
            if (!done) {
                message = tr(
                    "V Usnadnění zapněte nebo vypněte „Radar Watch: hlídky z navigace“. Když to Android odmítne, otevřete informace " +
                        "o aplikaci a v nabídce se třemi tečkami povolte omezená nastavení.",
                    "Turn “Radar Watch: patrols from navigation” on or off in Accessibility. If Android refuses, open the app info and " +
                        "allow restricted settings in the menu with three dots.",
                )
                startActivity(Intent(ACTION_ACCESSIBILITY_SETTINGS))
            }
            refresh()
            if (done) { // Android connects the service a moment later.
                readsScreens = on
                delay(2_000)
                refresh()
            }
        }
    }

    private fun switchLocationOn() {
        lifecycleScope.launch {
            val done = settings.root && withContext(Dispatchers.IO) { RootOps.switchLocationOn() }
            if (!done) startActivity(Intent(ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }

    private fun reapply() {
        if (settings.watching) WatchService.start(this)
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val TURN_ON = "com.ambry.radarwatch.ui.TurnOn"
        private const val TAG = "RadarWatch"

        /** Whether the driver can see the map right now. */
        @Volatile var visible = false
            private set
    }
}
