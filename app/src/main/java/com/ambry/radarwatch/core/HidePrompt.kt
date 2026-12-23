package com.ambry.radarwatch.core

/**
 * Chooses the camera that the driver can declare absent. It is offered only close to the place and stays for a while after
 * passing, when the driver knows. It never changes under the finger: another one has to wait until this one is gone.
 */
class HidePrompt {
    private var camera: SpeedCamera? = null
    private var seenMs = 0L

    fun onFix(ahead: List<CameraAhead>, timeMs: Long): SpeedCamera? {
        val current = camera
        if (current != null && ahead.any { it.camera.id == current.id && it.distance <= NEAR_METERS }) seenMs = timeMs
        else if (current == null || timeMs - seenMs > KEEP_MS) {
            camera = ahead.firstOrNull()?.takeIf { it.distance <= NEAR_METERS }?.camera
            seenMs = timeMs
        }
        return camera
    }

    fun clear() {
        camera = null
    }

    private companion object {
        const val NEAR_METERS = 300.0
        const val KEEP_MS = 20_000L
    }
}
