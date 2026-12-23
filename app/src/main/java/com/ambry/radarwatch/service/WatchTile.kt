package com.ambry.radarwatch.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import com.ambry.radarwatch.data.Settings
import com.ambry.radarwatch.ui.MainActivity
import kotlin.concurrent.thread

/** Switches watching on and off from the quick settings of the phone. */
class WatchTile : TileService() {
    override fun onStartListening() = show(WatchState.flow.value.mode != Mode.OFF)

    override fun onClick() {
        val settings = Settings(this)
        when {
            settings.controller -> openApp(MainActivity::class.java.name)
            settings.watching && WatchState.flow.value.mode != Mode.OFF -> {
                settings.watching = false
                if (settings.root) thread { RootOps.setWatched(false) }
                WatchService.stop(this)
                show(false)
            }
            startsAlone(settings) && start(settings) -> show(true)
            // Opening the app is enough when watching is wanted but not running.
            else -> openApp(MainActivity.TURN_ON)
        }
    }

    /** From the background Android gives neither the camera nor a location that is allowed only while using the app. */
    private fun startsAlone(settings: Settings): Boolean = !settings.signs && !settings.dashcam && granted(Manifest.permission.ACCESS_FINE_LOCATION) &&
        (Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    private fun start(settings: Settings): Boolean {
        val before = settings.watching
        settings.watching = true
        return try {
            WatchService.start(this)
            if (settings.root) thread { RootOps.setWatched(true) }
            true
        } catch (e: IllegalStateException) {
            Log.i(TAG, "Android refused a start from the tile: ${e.message}")
            settings.watching = before
            false
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // The replacement exists only since Android 14.
    private fun openApp(activity: String) {
        val intent = Intent().setClassName(this, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 6, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun show(on: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val TAG = "RadarWatch"
    }
}
