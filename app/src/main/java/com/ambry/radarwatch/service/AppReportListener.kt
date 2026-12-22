package com.ambry.radarwatch.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ambry.radarwatch.core.REPORTING_APPS
import com.ambry.radarwatch.core.isEnforcementReport
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow

/** Picks patrol and speed check reports out of notifications of navigation apps. Ignores all other apps. */
class AppReportListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = REPORTING_APPS[sbn.packageName] ?: return
        val extras = sbn.notification.extras
        val text = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT)
            .mapNotNull { extras.getCharSequence(it)?.toString() }.distinct().joinToString(", ")
        if (isEnforcementReport(text)) reports.tryEmit(app to text.take(MAX_TEXT))
    }

    companion object {
        private const val MAX_TEXT = 120

        /** App name and text of the report. */
        val reports = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
}
