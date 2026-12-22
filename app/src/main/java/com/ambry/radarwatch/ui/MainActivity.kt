package com.ambry.radarwatch.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ambry.radarwatch.data.CameraDb
import com.ambry.radarwatch.data.Settings
import com.ambry.radarwatch.service.RootOps
import com.ambry.radarwatch.service.WatchService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Options(
    val watching: Boolean,
    val voice: Boolean,
    val radio: Boolean,
    val signs: Boolean,
    val root: Boolean,
    val monitor: Boolean,
    val backgroundLocation: Boolean,
)

class MainActivity : ComponentActivity() {
    private lateinit var settings: Settings
    private var options by mutableStateOf(Options(false, false, false, false, false, false, false))
    private var message by mutableStateOf<String?>(null)
    private var rootBusy by mutableStateOf(false)

    private val watchPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            startWatching()
        } else {
            message = "Bez přesné polohy nejde radary hlídat. Povolte ji v nastavení aplikace."
        }
    }

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) setSigns(true) else message = "Čtení cedulí potřebuje přístup ke kameře."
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
                    setRoot = ::setRoot,
                    setMonitor = { settings.monitor = it; refresh(); reapply() },
                    switchLocationOn = ::switchLocationOn,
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
            settings.watching, settings.voice, settings.radio, settings.signs, settings.root, settings.monitor,
            Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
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
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        settings.signs = on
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
