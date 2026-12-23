package com.ambry.radarwatch

import android.Manifest
import android.content.ContentUris
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.MediaStore
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ambry.radarwatch.core.TrackPoint
import com.ambry.radarwatch.service.CameraJobs
import com.ambry.radarwatch.service.DashcamStorage
import com.ambry.radarwatch.service.RoadCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Records with the real camera and checks that the saved clip has no holes where files were joined. */
@RunWith(AndroidJUnit4::class)
class DashcamDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    @Test
    fun savesContinuousClipWhileReadingSigns() {
        for (permission in listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        }
        val saved = LinkedBlockingQueue<String>()
        val storage = DashcamStorage(context)
        val owner = Owner()
        lateinit var camera: RoadCamera
        instrumentation.runOnMainSync {
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            camera = RoadCamera(context, owner, storage, onSign = {}, onDashcamState = {}, onClipSaved = { saved += it.orEmpty() })
            camera.configure(CameraJobs(signs = true, dashcam = true, audio = true), minutes = 1)
        }
        try {
            repeat(RECORD_SECONDS) {
                Thread.sleep(1_000)
                storage.addTrackPoint(TrackPoint(System.currentTimeMillis(), 50.0, 14.5, 50 + it))
            }
            instrumentation.runOnMainSync(camera::saveClip)
            val name = checkNotNull(saved.poll(30, TimeUnit.SECONDS)) { "Saving did not finish" }
            assertTrue("Nothing was saved", name.isNotEmpty())
            checkClip(name)
        } finally {
            instrumentation.runOnMainSync {
                camera.release()
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    private fun checkClip(name: String) {
        val resolver = context.contentResolver
        val video = checkNotNull(find(name)) { "$name is not in the gallery" }
        val subtitles = find(name.replace(".mp4", ".srt"))
        try {
            val times = mapOf("video/" to mutableListOf<Long>(), "audio/" to mutableListOf())
            val extractor = MediaExtractor()
            extractor.setDataSource(context, video, null)
            val tracks = (0 until extractor.trackCount).map { index ->
                extractor.selectTrack(index)
                val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty()
                times.getValue(mime.substringBefore('/') + "/")
            }
            while (extractor.sampleTrackIndex >= 0) {
                tracks[extractor.sampleTrackIndex] += extractor.sampleTime
                extractor.advance()
            }
            extractor.release()
            assertEquals("Sound and picture expected", 2, tracks.size)
            for ((type, samples) in times) {
                val seconds = (samples.last() - samples.first()) / 1e6
                assertTrue("$type lasts only $seconds s", seconds > RECORD_SECONDS - 6)
                val hole = samples.zipWithNext { a, b -> b - a }.max() / 1_000
                assertTrue("$type has a hole of $hole ms", hole < 150)
            }
            assertNotNull("Subtitles are missing", subtitles)
            val text = resolver.openInputStream(subtitles!!)!!.bufferedReader().use { it.readText() }
            assertTrue(text, " km/h" in text)
        } finally {
            // Kept with "-e keep true" for looking at the picture.
            if (InstrumentationRegistry.getArguments().getString("keep") == null) {
                listOfNotNull(video, subtitles).forEach { resolver.delete(it, null, null) }
            }
        }
    }

    private fun find(name: String): Uri? {
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val columns = arrayOf(MediaStore.MediaColumns._ID)
        return context.contentResolver.query(files, columns, "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), null)
            ?.use { if (it.moveToFirst()) ContentUris.withAppendedId(files, it.getLong(0)) else null }
    }

    private companion object {
        const val RECORD_SECONDS = 26
    }
}
