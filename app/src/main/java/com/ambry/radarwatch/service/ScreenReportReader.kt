package com.ambry.radarwatch.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import com.ambry.radarwatch.core.REPORTING_APPS
import com.ambry.radarwatch.core.screenReport

/**
 * Reads warnings about patrols from the screen of a navigation app, which shows them there but seldom as a notification.
 * The system sends it nothing from other apps, see res/xml/screen_reader.xml, and it never clicks anything.
 */
class ScreenReportReader : AccessibilityService() {
    private var lastReadMs = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastReadMs < PERIOD_MS) return
        lastReadMs = now
        // Goes through all windows, so that split screen works as well.
        for (window in windows) {
            val root = window.root ?: continue
            val app = REPORTING_APPS[root.packageName?.toString()] ?: continue
            screenReport(texts(root))?.let { AppReportListener.reports.tryEmit(app to it) }
        }
    }

    override fun onInterrupt() = Unit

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
        private const val PERIOD_MS = 700L
        private const val MAX_NODES = 500

        fun isOn(context: Context): Boolean {
            val own = ComponentName(context, ScreenReportReader::class.java)
            return context.getSystemService(AccessibilityManager::class.java)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { ComponentName.unflattenFromString(it.id) == own }
        }
    }
}
