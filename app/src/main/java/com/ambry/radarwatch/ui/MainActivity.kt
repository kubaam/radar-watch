package com.ambry.radarwatch.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
import android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
import android.provider.Settings.ACTION_WIFI_SETTINGS
import android.provider.Settings.Panel
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.data.CameraDb
import com.ambry.radarwatch.data.Settings
import com.ambry.radarwatch.service.RootOps
import com.ambry.radarwatch.service.WatchService
import com.ambry.radarwatch.service.WatchState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Options(
    val watching: Boolean,
    val voice: Boolean,
    val radio: Boolean,
    val signs: Boolean,
    val dashcam: Boolean,
    val dashcamMinutes: Int,
    val dashcamAudio: Boolean,
    val root: Boolean,
    val monitor: Boolean,
    val backgroundLocation: Boolean,
    val appReports: Boolean,
)

class MainActivity : ComponentActivity() {
    private enum class CameraTarget { SIGNS, DASHCAM }

    private lateinit var settings: Settings
    private var options by mutableStateOf(
        Options(
            watching = false,
            voice = false,
            radio = false,
            signs = false,
            dashcam = false,
            dashcamMinutes = DashcamBufferPolicy.DEFAULT_BUFFER_MINUTES,
            dashcamAudio = false,
            root = false,
            monitor = false,
            backgroundLocation = false,
            appReports = false,
        ),
    )
    private var message by mutableStateOf<String?>(null)
    private var rootBusy by mutableStateOf(false)
    private var pendingCameraTarget: CameraTarget? = null

    private val watchPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            startWatching()
        } else {
            message = "Bez přesné polohy nejde radary hlídat. Povolte ji v nastavení aplikace."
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
                CameraTarget.DASHCAM -> "Palubní kamera potřebuje přístup ke kameře."
                else -> "Čtení cedulí potřebuje přístup ke kameře."
            }
        }
    }

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) setDashcamAudio(true) else message = "Nahrávání zvuku potřebuje přístup k mikrofonu."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        val db = CameraDb.get(this)
        setContent {
            WatchScreen(
                options = options,
                message = message,
                rootBusy = rootBusy,
                loadEvents = { withContext(Dispatchers.IO) { db.recentEvents(30) } },
                actions = Actions(
                    toggleWatching = ::toggleWatching,
                    report = { WatchService.start(this, WatchService.ACTION_REPORT) },
                    update = { WatchService.start(this, WatchService.ACTION_UPDATE) },
                    setVoice = { settings.voice = it; refresh() },
                    setRadio = { settings.radio = it; refresh(); reapply() },
                    setSigns = ::setSigns,
                    setDashcam = ::setDashcam,
                    setDashcamAudio = ::setDashcamAudio,
                    setDashcamMinutes = {
                        settings.dashcamMinutes = DashcamBufferPolicy.sanitizeBufferMinutes(it)
                        refresh()
                        reapply()
                    },
                    saveDashcamClip = { WatchService.start(this, WatchService.ACTION_SAVE_DASHCAM) },
                    setRoot = ::setRoot,
                    setMonitor = { settings.monitor = it; refresh(); reapply() },
                    switchLocationOn = ::switchLocationOn,
                    setAppReports = ::setAppReports,
                    openWifi = {
                        startActivity(Intent(if (Build.VERSION.SDK_INT >= 29) Panel.ACTION_WIFI else ACTION_WIFI_SETTINGS))
                    },
                    openAppSettings = {
                        startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                    },
                ),
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        // Also brings back a service that was killed, and lets it use the camera again.
        if (settings.watching && granted(Manifest.permission.ACCESS_FINE_LOCATION)) WatchService.start(this)
    }

    private fun refresh() {
        options = Options(
            watching = settings.watching,
            voice = settings.voice,
            radio = settings.radio,
            signs = settings.signs,
            dashcam = settings.dashcam,
            dashcamMinutes = DashcamBufferPolicy.sanitizeBufferMinutes(settings.dashcamMinutes),
            dashcamAudio = settings.dashcamAudio,
            root = settings.root,
            monitor = settings.monitor,
            backgroundLocation = Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            appReports = packageName in NotificationManagerCompat.getEnabledListenerPackages(this),
        )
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
            if (done) settings.root = on else message = "Root přístup se nepodařilo získat. Povolte aplikaci v Magisku."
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
}
