package com.ambry.radarwatch.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.ambry.radarwatch.core.REPORTING_APPS
import com.ambry.radarwatch.core.screenReport
import kotlin.concurrent.thread

/**
 * Reads warnings about patrols from the screen of a navigation app, which shows them there but seldom as a notification.
 * The system sends it nothing from other apps, see res/xml/screen_reader.xml, and it never clicks anything,
 * it only closes dialogs of an app that runs unseen.
 */
class ScreenReportReader : AccessibilityService() {
    private var lastReadMs = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val readLater = Runnable(::read)
    private var waiting = false
    private val closeDialog = Runnable(::uncover)
    private var closing = false

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val wait = lastReadMs + PERIOD_MS - SystemClock.elapsedRealtime()
        if (wait <= 0) read()
        // The warning may be the last thing that changes for a while, so it must not get lost.
        else if (!waiting) waiting = handler.postDelayed(readLater, wait)
    }

    private fun read() {
        handler.removeCallbacks(readLater)
        waiting = false
        // Goes through all windows, so that split screen and the hidden display of Waze work as well.
        for (window in allWindows()) {
            val root = window.root ?: continue
            val app = REPORTING_APPS[root.packageName?.toString()] ?: continue
            screenReport(texts(root))?.let { AppReportListener.reports.tryEmit(app to it) }
        }
        // Always later: the event about a dialog comes before the dialog is among the windows, and none follows.
        if (!closing && HiddenWaze.displayId != null) closing = handler.postDelayed(closeDialog, DIALOG_MS)
        lastReadMs = SystemClock.elapsedRealtime() // Counted from the end, so that a slow phone still rests in between.
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(readLater)
        handler.removeCallbacks(closeDialog)
        super.onDestroy()
    }

    /**
     * The hidden display of Waze when an offer or a question lies over its map: warnings do not show then, and the driver
     * cannot answer what is not seen. The map fills the display and its window has a name, a dialog lacks one or the other.
     */
    private fun coveredDisplay(): Int? {
        val id = HiddenWaze.displayId ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val windows = windowsOnAllDisplays[id].orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val covered = windows.isNotEmpty() && windows.none { window ->
            val bounds = Rect().also(window::getBoundsInScreen)
            !window.title.isNullOrEmpty() && bounds.width() >= HiddenWaze.WIDTH && bounds.height() >= HiddenWaze.HEIGHT
        }
        return id.takeIf { covered }
    }

    private fun uncover() {
        closing = false
        val id = coveredDisplay() ?: return
        Log.i("RadarWatch", "Closing what lies over the map of Waze")
        thread { RootOps.pressBack(id) }
    }

    private fun allWindows(): List<AccessibilityWindowInfo> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return windows
        val displays = windowsOnAllDisplays
        return (0 until displays.size()).flatMap(displays::valueAt)
    }

    /** Texts in reading order. The limit protects from maps that describe every street. */
    private fun texts(root: AccessibilityNodeInfo): List<String> {
        val texts = mutableListOf<String>()
        val waiting = ArrayDeque(listOf(root))
        var visited = 0
        while (waiting.isNotEmpty() && visited++ < MAX_NODES) {
            val node = waiting.removeLast()
            if (!node.isVisibleToUser) continue
            (node.text ?: node.contentDescription)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { texts += it }
            for (index in node.childCount - 1 downTo 0) node.getChild(index)?.let(waiting::addLast)
        }
        return texts
    }

    companion object {
        private const val PERIOD_MS = 1_000L
        private const val DIALOG_MS = 5_000L
        private const val MAX_NODES = 500

        fun isOn(context: Context): Boolean {
            val own = ComponentName(context, ScreenReportReader::class.java)
            return context.getSystemService(AccessibilityManager::class.java)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { ComponentName.unflattenFromString(it.id) == own }
        }
    }
}
