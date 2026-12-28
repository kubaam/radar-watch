package com.ambry.radarwatch.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AlertTypeTest {
    @Test
    fun `an urgent camera does not cut off news of the police or of another camera`() {
        val cutOff = AlertType.entries.filterNot { it.mustBeHeard }.toSet()
        val traffic = CameraKind.TRAFFIC.map(AlertType::of)
        assertEquals(traffic.toSet() + setOf(AlertType.SPEEDING, AlertType.GPS, AlertType.DASHCAM), cutOff)
    }
}
