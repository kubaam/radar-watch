package com.ambry.radarwatch.service

import com.ambry.radarwatch.core.CameraAhead
import com.ambry.radarwatch.core.Fix
import com.ambry.radarwatch.core.SpeedCamera
import kotlinx.coroutines.flow.MutableStateFlow

enum class Mode { OFF, PARKED, DRIVING }

data class WatchState(
    val mode: Mode = Mode.OFF,
    val fix: Fix? = null,
    val ahead: List<CameraAhead> = emptyList(),
    val around: List<SpeedCamera> = emptyList(),
    val sectionAverageKph: Double? = null,
    val sectionLimitKph: Int? = null,
    /** See [com.ambry.radarwatch.core.SectionTracker.adviceKph]. */
    val sectionAdviceKph: Int? = null,
    /** Limit of the road under the car, null when the map does not know it. */
    val roadLimitKph: Int? = null,
    /** Location is switched off in the phone, so nothing can be watched. */
    val gpsOff: Boolean = false,
    val signCameraOn: Boolean = false,
    val cameraCount: Int = 0,
    /** Places the user has hidden. Null from a phone with version 1.3 or older, which cannot hide on command. */
    val hiddenCount: Int? = null,
    /** The camera that the driver can declare absent now, see [com.ambry.radarwatch.core.HidePrompt]. */
    val nearby: SpeedCamera? = null,
    /** Patrols of the group arrive at once. */
    val groupOnline: Boolean = false,
    val updating: Boolean = false,
    /** Bumped whenever the event log changes. */
    val eventVersion: Int = 0,
    val legalWarning: String? = null,
    /** How the phone gets to the internet, null when it does not. */
    val internet: String? = null,
    val dashcamRecording: Boolean = false,
    val dashcamBufferSeconds: Int = 0,
    val dashcamSavedCount: Int = 0,
    val dashcamSaving: Boolean = false,
    /** The phone cannot show the live preview together with recording. */
    val dashcamPreviewUnsupported: Boolean = false,
) {
    companion object {
        /** Shared between the service and the UI, which live in the same process. */
        val flow = MutableStateFlow(WatchState())
    }
}
