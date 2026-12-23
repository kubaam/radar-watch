package com.ambry.radarwatch.core

/**
 * Chooses the camera that the driver can declare absent. It is offered only close to the place and stays for a while after
 * passing, when the driver knows. It never changes under the finger: another one has to wait until this one is gone. Only
 * trouble in traffic gives way to a camera or a patrol, which would be passed meanwhile.
 */
class HidePrompt {
    private var camera: SpeedCamera? = null
    private var seenMs = 0L

    fun onFix(ahead: List<CameraAhead>, timeMs: Long): SpeedCamera? {
        val close = ahead.filter { it.distance <= NEAR_METERS }.map { it.camera }
        val watcher = close.find { !it.kind.isTraffic }
        val current = camera?.takeUnless { it.kind.isTraffic && watcher != null }
        if (current != null && close.any { it.id == current.id }) seenMs = timeMs
        else if (current == null || timeMs - seenMs > KEEP_MS) {
            camera = watcher ?: close.firstOrNull()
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
