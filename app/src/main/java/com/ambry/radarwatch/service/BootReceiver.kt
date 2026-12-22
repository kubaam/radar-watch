package com.ambry.radarwatch.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ambry.radarwatch.data.Settings
import kotlin.concurrent.thread

/** Resumes watching after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED) return
        val updated = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        val settings = Settings(context)
        if (updated) AppUpdater.onUpdated(context)
        if (settings.linkAddress.isNotEmpty()) LinkService.start(context)
        // With root the watchdog starts the service instead: only that way may it use the camera.
        if (settings.watching && !(settings.root && (settings.signs || settings.dashcam))) WatchService.start(context)
        if (updated && settings.root) {
            val pending = goAsync()
            thread {
                try {
                    // The new version may bring a new watchdog script.
                    if (RootOps.enable(context) && !settings.watching) RootOps.setWatched(false)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    private companion object {
        val HANDLED = setOf(
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}
