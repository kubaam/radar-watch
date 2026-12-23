package com.ambry.radarwatch.service

import androidx.camera.core.Preview

/**
 * Bridges the dashcam preview surface between the small preview window in the activity
 * (an [androidx.camera.view.PreviewView]) and [RoadCamera] in the service. Both live in the same
 * process. The window attaches its surface provider while it is on screen; [RoadCamera] then binds
 * a second CameraX [Preview] to it, in addition to the one that feeds the recorder. Everything here
 * runs on the main thread.
 */
object DashcamPreview {
    @Volatile
    var provider: Preview.SurfaceProvider? = null
        private set

    private var onChange: (() -> Unit)? = null

    /** The service registers here so it can rebind the camera when the window appears or leaves. */
    fun onChanged(listener: (() -> Unit)?) {
        onChange = listener
    }

    fun attach(surfaceProvider: Preview.SurfaceProvider) {
        provider = surfaceProvider
        onChange?.invoke()
    }

    fun detach(surfaceProvider: Preview.SurfaceProvider) {
        if (provider === surfaceProvider) {
            provider = null
            onChange?.invoke()
        }
    }
}
