package com.ambry.radarwatch.service

import android.content.Context
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.ambry.radarwatch.core.SignText
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/** Reads road signs through the back camera, about three frames per second. Images never leave memory. */
class SignCamera(private val context: Context, private val owner: LifecycleOwner, private val onSign: () -> Unit) {
    private val executor = Executors.newSingleThreadExecutor()
    private val recognizer = lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var provider: ProcessCameraProvider? = null
    private var wanted = false
    private var lastFrame = 0L

    fun start() {
        if (wanted) return
        wanted = true
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({ if (wanted) bind(future.get()) }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        wanted = false
        provider?.unbindAll()
        provider = null
    }

    fun release() {
        stop()
        executor.shutdown()
        if (recognizer.isInitialized()) recognizer.value.close()
    }

    private fun bind(cameraProvider: ProcessCameraProvider) {
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                ).build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(executor, ::analyze)
        try {
            cameraProvider.unbindAll()
            val camera = cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
            // Measured on a POCO F1: a sign must be 70 px wide in a Full HD frame, and bigger frames read worse.
            // Zooming doubles the reading distance and still uses real sensor pixels.
            val maxZoom = camera.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
            camera.cameraControl.setZoomRatio(minOf(ZOOM, maxZoom))
            provider = cameraProvider
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "No usable back camera", e)
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyze(frame: ImageProxy) {
        val image = frame.image
        val now = System.nanoTime() / 1_000_000
        if (image == null || now - lastFrame < FRAME_PERIOD_MS) {
            frame.close()
            return
        }
        lastFrame = now
        recognizer.value.process(InputImage.fromMediaImage(image, frame.imageInfo.rotationDegrees))
            .addOnSuccessListener { if (SignText.isEnforcementSign(it.text)) onSign() }
            .addOnFailureListener { Log.w(TAG, "Text recognition failed", it) }
            .addOnCompleteListener { frame.close() }
    }

    private companion object {
        const val TAG = "RadarWatch"
        const val FRAME_PERIOD_MS = 300L
        const val ZOOM = 2f
    }
}
