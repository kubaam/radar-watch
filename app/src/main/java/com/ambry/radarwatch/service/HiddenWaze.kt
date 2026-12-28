package com.ambry.radarwatch.service

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplayConfig
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import com.ambry.radarwatch.data.Settings
import java.util.concurrent.Executors

/**
 * Keeps Waze open on a display that exists only in memory, so that [ScreenReportReader] reads its warnings and the driver
 * never sees it. Only root may open another app there.
 */
class HiddenWaze(private val context: Context) {
    private class Screen(val id: Int, val close: () -> Unit)

    private val settings = Settings(context)
    private val displays = context.getSystemService(DisplayManager::class.java)
    @Volatile private var screen: Screen? = null
    @Volatile private var opening = false
    @Volatile private var checkedAt = 0L

    /** Only for the shell. */
    @Volatile private var driversOwn = false

    /**
     * Called again and again during a drive, so that Waze comes back when it crashed or Android closed it. [soon] says that
     * the car is about to set off: Radar Watch covers the Waze of the driver then, and it has to be noticed before.
     */
    fun run(wanted: Boolean, soon: Boolean = false) {
        val open = screen
        when {
            !wanted && open == null && !opening -> shell.execute {
                unmute() // The app may have died during a drive.
                driversOwn = soon && (driversOwn || isInFront())
            }
            !wanted -> close()
            open == null -> if (!opening) open()
            displays.getDisplay(open.id) == null -> close() // Its process has died, the next call makes a new one.
            SystemClock.elapsedRealtime() - checkedAt > CHECK_MS -> launch(open.id)
        }
    }

    private fun open() {
        if (component() == null) return
        opening = true
        shell.execute {
            val new = trustedScreen() ?: ownScreen()
            screen = new
            displayId = new?.id
            opening = false
            if (new != null) launch(new.id)
        }
    }

    private fun trustedScreen(): Screen? {
        // One that is just going away may still be listed.
        val name = "$NAME ${SystemClock.elapsedRealtime()}"
        if (RootOps.startHiddenDisplay(context.packageCodePath, name)) {
            repeat(DISPLAY_TRIES) {
                displays.displays.find { it.name == name }?.let { return Screen(it.displayId) { RootOps.stopHiddenDisplay() } }
                SystemClock.sleep(DISPLAY_PAUSE_MS)
            }
        }
        Log.w(TAG, "No trusted display, Waze may show up for a moment when it starts")
        RootOps.stopHiddenDisplay()
        return null
    }

    @SuppressLint("WrongConstant") // Because of DESTROY_CONTENT_ON_REMOVAL.
    private fun ownScreen(): Screen? {
        val pictures = HiddenDisplay.drain(WIDTH, HEIGHT)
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
            return null
        }
        return Screen(display.display.displayId) {
            display.release()
            pictures.close()
        }
    }

    private fun component() = context.packageManager.getLaunchIntentForPackage(PACKAGE)?.component

    private fun launch(id: Int) {
        val waze = component() ?: return
        checkedAt = SystemClock.elapsedRealtime()
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val unlock = keyguard.isKeyguardLocked && !keyguard.isKeyguardSecure
        shell.execute {
            if (RootOps.isOpen(PACKAGE, id)) return@execute
            // The driver navigates with it, so it stays on the screen and keeps its voice. It is read there as well.
            driversOwn = driversOwn || isInFront()
            if (driversOwn && RootOps.isOpen(PACKAGE, Display.DEFAULT_DISPLAY)) return@execute unmute()
            Log.i(TAG, "Opening Waze on display $id")
            // Its warnings are announced by this app, two voices at once would only disturb.
            settings.wazeMuted = true
            if (!RootOps.setMuted(PACKAGE, true)) Log.w(TAG, "Waze could not be muted")
            if (!RootOps.openOnDisplay(waze, id, unlock)) Log.w(TAG, "Waze did not open on display $id")
        }
    }

    private fun close() {
        displayId = null
        shell.execute {
            val old = screen ?: return@execute
            screen = null
            displayId = null
            // First, or Android would move it to the driver's screen. One that the driver has opened there goes on.
            if (!RootOps.isOpen(PACKAGE, Display.DEFAULT_DISPLAY)) RootOps.stopApp(PACKAGE)
            unmute()
            driversOwn = false
            old.close()
        }
    }

    private fun isInFront() = RootOps.isOpen(PACKAGE, Display.DEFAULT_DISPLAY, visible = true)

    private fun unmute() {
        if (settings.wazeMuted && RootOps.setMuted(PACKAGE, false)) settings.wazeMuted = false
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
        const val DENSITY = 200
        /** Longer than Waze needs to start. */
        private const val CHECK_MS = 25_000L
        private const val NAME = "Radar Watch"

        /** The process of the display needs a second or two, more on a phone that has just started. */
        private const val DISPLAY_TRIES = 80
        private const val DISPLAY_PAUSE_MS = 100L

        /** Warnings stay for seconds, so more would only heat the phone. */
        private const val PICTURES_PER_SECOND = 10f

        /** Closes what is on the display together with it, should this app die. Not in the SDK, Android ignores what it does not know. */
        private const val DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        // Public, because accessibility services do not see private displays.
        private const val FLAGS = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DESTROY_CONTENT_ON_REMOVAL

        /** Accessibility services read other displays since Android 11. */
        fun possible(root: Boolean): Boolean = root && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

        /** Android 12L is the first that opens another app beside this one by itself. */
        fun possibleBeside(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2
    }
}
