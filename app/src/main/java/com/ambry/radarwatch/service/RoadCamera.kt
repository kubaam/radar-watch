package com.ambry.radarwatch.service

import android.content.Context
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.ambry.radarwatch.core.SignText
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class DashcamState(
    val recording: Boolean = false,
    val bufferSeconds: Int = 0,
    val savedCount: Int = 0,
    val saving: Boolean = false,
    val previewUnsupported: Boolean = false,
    /** The camera sends no pictures, so nothing is recorded although it should be. */
    val stalled: Boolean = false,
)

data class CameraJobs(val signs: Boolean = false, val dashcam: Boolean = false, val audio: Boolean = false)

/** Shares the rear camera between sign reading and the dashcam. Call it on the main thread. */
class RoadCamera(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val storage: DashcamStorage,
    /** No new sign can come into view, so reading would only heat the phone. Asked on another thread. */
    private val standing: () -> Boolean,
    private val onSign: () -> Unit,
    private val onDashcamState: (DashcamState) -> Unit,
    /** Gets null when there was nothing to save or no space. */
    private val onClipSaved: (String?) -> Unit,
) {
    private val analyzerExecutor = Executors.newSingleThreadExecutor()

    /** Silently drops work after [release]; an unsaved clip is finished on the next ride. */
    private val ioExecutor =
        ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue(), ThreadPoolExecutor.DiscardPolicy())
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recognizer = lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private var jobs = CameraJobs()
    @Volatile private var bufferMinutes = 1
    private var bound = false
    private var analysis: ImageAnalysis? = null
    private var encoder: DashcamEncoder? = null
    private var recovered = false
    @Volatile private var published = false
    private var publishTries = 0

    /** When the camera was started or the last video file was finished, whichever came later. */
    @Volatile private var lastSegmentAt = 0L

    /** The camera sends no pictures, for example because another app took it. Lasts until the next finished file. */
    @Volatile private var stalled = false
    private var saving = false

    /** Minutes of a clip asked for while another one is being saved. */
    private var saveAgain: Int? = null
    private var savedCount = 0
    private var released = false
    private var lastFrameMs = 0L

    /** Stays until the jobs change. Trying again with every appearance of the window would keep cutting the recording. */
    private var previewUnsupported = false
    private var boundWindow: Preview.SurfaceProvider? = null
    private val rebindSoon = Runnable(::rebind)

    /** How far the phone is turned clockwise from upright. A mount may hold it either way. */
    @Volatile private var turnedDegrees = 0
    @Volatile private var sensorDegrees = 90
    private val orientation = object : OrientationEventListener(context) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees == ORIENTATION_UNKNOWN) return
            turnedDegrees = (degrees + 45) / 90 % 4 * 90
            analysis?.targetRotation = surfaceRotation()
        }
    }

    init {
        DashcamPreview.onChanged {
            // Turning the phone replaces one window by another; wait for the second one.
            mainHandler.removeCallbacks(rebindSoon)
            mainHandler.postDelayed(rebindSoon, REBIND_AFTER_MS)
        }
    }

    fun configure(wanted: CameraJobs, minutes: Int) {
        if (released) return
        bufferMinutes = minutes
        if (wanted.dashcam && !recovered) {
            recovered = true
            ioExecutor.execute {
                storage.deleteBrokenFiles()
                if (storage.isPending()) export(bufferMinutes)
            }
        }
        if (!published && storage.isUnlocked()) {
            published = true
            // Not forever: a file that the gallery refuses for good would be copied again and again.
            ioExecutor.execute { published = storage.publishWaiting() || ++publishTries >= MAX_PUBLISH_TRIES }
        }
        if (!wanted.dashcam) stalled = false
        if (wanted == jobs && wanted.dashcam && bound && SystemClock.elapsedRealtime() - lastSegmentAt > STALLED_MS) {
            Log.w(TAG, "The camera sends no pictures, starting it again")
            stalled = true
            bound = false
            publish()
        }
        if (wanted == jobs && (bound || !(wanted.signs || wanted.dashcam))) return
        if (wanted != jobs) previewUnsupported = false
        jobs = wanted
        val provider = ProcessCameraProvider.getInstance(context)
        provider.addListener({ if (!released) bind(provider.get()) }, mainExecutor)
    }

    /** Saves the last minute, which includes the next few seconds. Older video would only fill the phone. */
    fun onIncident() {
        ioExecutor.execute(storage::markPending)
        // Only finished files survive when the phone dies, so close the one with the impact and the one with what followed.
        encoder?.roll {}
        mainHandler.postDelayed({ encoder?.roll {} }, IMPACT_MS)
        mainHandler.postDelayed({ saveClip(1) }, AFTER_INCIDENT_MS)
    }

    /** Saves the last [minutes], by default everything in the buffer. */
    fun saveClip(minutes: Int = bufferMinutes) {
        if (released) return
        if (saving) {
            saveAgain = maxOf(minutes, saveAgain ?: 0)
            return
        }
        saving = true
        ioExecutor.execute(storage::markPending)
        publish()
        val finish = { ioExecutor.execute { export(minutes) } }
        encoder?.roll(finish) ?: finish()
    }

    fun release() {
        released = true
        DashcamPreview.onChanged(null)
        orientation.disable()
        mainHandler.removeCallbacksAndMessages(null)
        // Ends the encoder as well, through the result of its surface request.
        if (bound) ProcessCameraProvider.getInstance(context).get().unbindAll()
        analyzerExecutor.shutdown()
        ioExecutor.shutdown()
        if (recognizer.isInitialized()) recognizer.value.close()
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bind(provider: ProcessCameraProvider) {
        provider.unbindAll()
        bound = false
        analysis = null
        if (!jobs.signs && !jobs.dashcam) {
            orientation.disable()
            publish()
            return
        }
        orientation.enable()
        val fullHd = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).setResolutionStrategy(
            ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
        ).build()
        val reader = if (!jobs.signs) null else ImageAnalysis.Builder()
            .setResolutionSelector(fullHd)
            .setTargetRotation(surfaceRotation())
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build().also { it.setAnalyzer(analyzerExecutor, ::analyzeSign) }
        val recorder = if (!jobs.dashcam) null else Preview.Builder()
            .setResolutionSelector(fullHd)
            .setTargetFrameRate(Range(DashcamEncoder.FPS, DashcamEncoder.FPS))
            .also {
                // Autofocus would lock on dirt and reflections on the windscreen, so focus on infinity.
                Camera2Interop.Extender(it)
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                    .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0f)
            }
            .build().also { it.setSurfaceProvider(mainExecutor, ::startEncoder) }
        // A second preview feeds the small live window in the app, when it is on screen.
        val windowProvider = if (jobs.dashcam && !previewUnsupported) DashcamPreview.provider else null
        val window = if (windowProvider == null) null else Preview.Builder()
            .setResolutionSelector(fullHd)
            .build().also { it.setSurfaceProvider(windowProvider) }
        boundWindow = windowProvider
        var camera = tryBind(provider, listOfNotNull(reader, recorder, window))
        if (camera == null && window != null) {
            // This phone cannot run two previews at once, so drop the window and keep recording.
            Log.w(TAG, "No live preview together with recording on this phone")
            camera = tryBind(provider, listOfNotNull(reader, recorder))
            previewUnsupported = camera != null
        }
        if (camera != null) {
            sensorDegrees = camera.cameraInfo.sensorRotationDegrees
            // The dashcam needs the full view.
            if (!jobs.dashcam) {
                val maxZoom = camera.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
                camera.cameraControl.setZoomRatio(minOf(SIGN_ZOOM, maxZoom))
            }
            analysis = reader
            bound = true
            lastSegmentAt = SystemClock.elapsedRealtime()
        }
        publish()
    }

    private fun tryBind(provider: ProcessCameraProvider, uses: List<UseCase>): Camera? = try {
        provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, *uses.toTypedArray())
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "The camera does not support $jobs", e)
        null
    } catch (e: IllegalStateException) {
        Log.w(TAG, "The camera cannot be used now", e)
        null
    }

    /** Rebinds so the live preview is added or removed as the window comes and goes. */
    private fun rebind() {
        if (released || !bound || !jobs.dashcam || previewUnsupported || DashcamPreview.provider === boundWindow) return
        val provider = ProcessCameraProvider.getInstance(context)
        provider.addListener({ if (!released) bind(provider.get()) }, mainExecutor)
    }

    private fun startEncoder(request: SurfaceRequest) {
        val created = try {
            DashcamEncoder(
                request.resolution, jobs.audio, storage.bufferDir,
                rotation = { (sensorDegrees + turnedDegrees) % 360 },
                onSegment = { file ->
                    lastSegmentAt = SystemClock.elapsedRealtime()
                    stalled = false
                    ioExecutor.execute {
                        storage.sync(file)
                        // Everything may still be needed while a clip waits to be saved.
                        if (!storage.isPending()) storage.prune(bufferMinutes)
                        mainExecutor.execute(::publish)
                    }
                },
                onError = { mainExecutor.execute { bound = false } }, // The next configure() starts again.
            )
        } catch (e: IOException) {
            Log.e(TAG, "No video encoder", e)
            null
        } catch (e: IllegalStateException) {
            Log.e(TAG, "The video encoder did not start", e)
            null
        }
        if (created == null) {
            request.willNotProvideSurface()
            bound = false
            return
        }
        Log.i(TAG, "Dashcam records ${request.resolution}, sound ${jobs.audio}")
        encoder = created
        publish()
        request.provideSurface(created.surface, mainExecutor) {
            created.stop()
            if (encoder === created) encoder = null
            publish()
        }
    }

    /** Runs on [ioExecutor]. */
    private fun export(minutes: Int) {
        val name = storage.exportClip(minutes)
        if (storage.hasWaiting()) {
            // The next configure() moves it to the gallery.
            publishTries = 0
            published = false
        }
        storage.clearPending()
        storage.prune(bufferMinutes)
        onClipSaved(name)
        mainExecutor.execute {
            if (name != null) savedCount++
            saving = false
            publish()
            saveAgain?.let {
                saveAgain = null
                saveClip(it)
            }
        }
    }

    private fun publish() {
        if (released) return
        val state = DashcamState(encoder != null && !stalled, 0, savedCount, saving, previewUnsupported, stalled)
        ioExecutor.execute { onDashcamState(state.copy(bufferSeconds = storage.bufferedSeconds())) }
    }

    private fun surfaceRotation(): Int = when (turnedDegrees) {
        90 -> Surface.ROTATION_270
        180 -> Surface.ROTATION_180
        270 -> Surface.ROTATION_90
        else -> Surface.ROTATION_0
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyzeSign(frame: ImageProxy) {
        val image = frame.image
        val now = System.nanoTime() / 1_000_000
        if (image == null || now - lastFrameMs < SIGN_FRAME_PERIOD_MS || standing()) {
            frame.close()
            return
        }
        lastFrameMs = now
        recognizer.value.process(InputImage.fromMediaImage(image, frame.imageInfo.rotationDegrees))
            .addOnSuccessListener { if (SignText.isEnforcementSign(it.text)) onSign() }
            .addOnFailureListener { Log.w(TAG, "Text recognition failed", it) }
            .addOnCompleteListener { frame.close() }
    }

    private companion object {
        const val TAG = "RadarWatch"
        const val SIGN_FRAME_PERIOD_MS = 300L
        const val SIGN_ZOOM = 2f
        const val AFTER_INCIDENT_MS = 15_000L
        const val IMPACT_MS = 3_000L
        const val MAX_PUBLISH_TRIES = 6

        /** A file is finished every ten seconds, the first one a little later. */
        const val STALLED_MS = 30_000L
        const val REBIND_AFTER_MS = 500L
    }
}
