package com.ambry.radarwatch.service

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors

/**
 * Keeps Waze open on a display that exists only in memory, so that [ScreenReportReader] reads its warnings and the driver
 * never sees it. Only root may open another app there.
 */
class HiddenWaze(private val context: Context) {
    private class Screen(val display: VirtualDisplay, val pictures: ImageReader)

    private var screen: Screen? = null
    private var checkedAt = 0L

    /** Called again and again during a drive, so that Waze comes back when it crashed or Android closed it. */
    fun run(wanted: Boolean) {
        val open = screen
        when {
            !wanted -> close()
            open == null -> open()
            SystemClock.elapsedRealtime() - checkedAt > CHECK_MS -> launch(open.display.display.displayId, onlyIfGone = true)
        }
    }

    @SuppressLint("WrongConstant") // Because of DESTROY_CONTENT_ON_REMOVAL.
    private fun open() {
        if (component() == null) return
        val pictures = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 2)
        // Nobody looks at the pictures, but Waze would stop drawing if they were not taken away.
        pictures.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(Looper.getMainLooper()))
        val displays = context.getSystemService(DisplayManager::class.java)
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            displays.createVirtualDisplay(
                VirtualDisplayConfig.Builder(NAME, WIDTH, HEIGHT, DENSITY).setSurface(pictures.surface).setFlags(FLAGS)
                    .setRequestedRefreshRate(PICTURES_PER_SECOND).build(),
            )
        } else {
            displays.createVirtualDisplay(NAME, WIDTH, HEIGHT, DENSITY, pictures.surface, FLAGS)
        }
        if (display == null) {
            pictures.close()
            return
        }
        screen = Screen(display, pictures)
        displayId = display.display.displayId
        launch(display.display.displayId, onlyIfGone = false)
    }

    private fun component() = context.packageManager.getLaunchIntentForPackage(PACKAGE)?.component

    private fun launch(id: Int, onlyIfGone: Boolean) {
        val waze = component() ?: return
        checkedAt = SystemClock.elapsedRealtime()
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val unlock = keyguard.isKeyguardLocked && !keyguard.isKeyguardSecure
        shell.execute {
            if (onlyIfGone && RootOps.isOpen(PACKAGE)) return@execute
            Log.i(TAG, "Opening Waze on display $id")
            // Its warnings are announced by this app, two voices at once would only disturb.
            if (!RootOps.setMuted(PACKAGE, true)) Log.w(TAG, "Waze could not be muted")
            if (!RootOps.openOnDisplay(waze, id, unlock)) Log.w(TAG, "Waze did not open on display $id")
        }
    }

    private fun close() {
        val old = screen ?: return
        screen = null
        displayId = null
        shell.execute {
            // First, or Android would move it to the driver's screen.
            RootOps.stopApp(PACKAGE)
            RootOps.setMuted(PACKAGE, false) // Opened by hand, it speaks again.
            old.display.release()
            old.pictures.close()
        }
    }

    companion object {
        const val PACKAGE = "com.waze"

        /** Where Waze runs unseen, null when it does not. */
        @Volatile var displayId: Int? = null
            private set

        private const val TAG = "RadarWatch"

        /** One for all, so that a service that starts again waits until the previous one has closed Waze. */
        private val shell = Executors.newSingleThreadExecutor()
        // On its side: upright, Waze unfolds its list of places and shows no warnings.
        const val WIDTH = 960
        const val HEIGHT = 540
        private const val DENSITY = 200
        /** Longer than Waze needs to start. */
        private const val CHECK_MS = 25_000L
        private const val NAME = "Radar Watch"

        /** Warnings stay for seconds, so more would only heat the phone. */
        private const val PICTURES_PER_SECOND = 10f

        /** Closes what is on the display together with it, should this app die. Not in the SDK, Android ignores what it does not know. */
        private const val DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        // Public, because accessibility services do not see private displays.
        private const val FLAGS = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DESTROY_CONTENT_ON_REMOVAL

        /** Accessibility services read other displays since Android 11. */
        fun possible(root: Boolean): Boolean = root && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    }
}
