package com.ambry.radarwatch

import android.app.NotificationManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ambry.radarwatch.data.Settings
import com.ambry.radarwatch.service.LinkService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The link must survive the other phone being away, in both roles. Talking to it needs two phones. */
@RunWith(AndroidJUnit4::class)
class LinkDeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun waitsForAbsentPhoneInBothRoles() {
        val settings = Settings(context)
        val address = settings.linkAddress
        val controller = settings.controller
        try {
            settings.linkAddress = "02:00:00:00:00:01"
            for (role in listOf(true, false)) {
                settings.controller = role
                LinkService.start(context)
                Thread.sleep(4_000)
                assertTrue("controller=$role", notified())
            }
            LinkService.stop(context)
            // The system removes the notification with a delay.
            for (second in 1..10) if (notified()) Thread.sleep(1_000)
            assertFalse(notified())
        } finally {
            settings.linkAddress = address
            settings.controller = controller
            Thread.sleep(500) // Settings are written in the background and the test process ends right away.
        }
    }

    private fun notified(): Boolean =
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .any { it.notification.channelId == "link" && it.tag == null } // Android adds a tagged summary of its own.
}
