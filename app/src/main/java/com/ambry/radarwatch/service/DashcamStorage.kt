package com.ambry.radarwatch.service

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.ambry.radarwatch.core.ClipSpan
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.SegmentInfo
import com.ambry.radarwatch.core.TrackPoint
import com.ambry.radarwatch.core.clipSubtitles
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The rolling buffer on disk and saving it as one clip. Must not be used before the first unlock
 * after a reboot, the storage is encrypted until then.
 */
class DashcamStorage(private val context: Context) {
    private val baseDir: File by lazy { context.getExternalFilesDir("dashcam") ?: File(context.filesDir, "dashcam") }
    val bufferDir: File by lazy { File(baseDir, "buffer").apply { mkdirs() } }
    private val savedDir: File by lazy { File(baseDir, "saved").apply { mkdirs() } }

    /** Lies on the disk while a clip waits to be saved, so that it gets saved even after a crash. */
    private val pendingMark: File by lazy { File(baseDir, "pending") }
    private val createdMs = System.currentTimeMillis()
    private val track = ArrayDeque<TrackPoint>()

    fun hasSpace(): Boolean = bufferDir.usableSpace > MIN_FREE_BYTES

    fun markPending() {
        try {
            pendingMark.createNewFile()
        } catch (e: IOException) {
            Log.w(TAG, "The clip would not survive a restart", e)
        }
    }

    fun isPending(): Boolean = pendingMark.exists()

    fun clearPending() {
        pendingMark.delete()
    }

    /** Files that were being written when the app died have no index and cannot be played. */
    fun deleteBrokenFiles() {
        bufferDir.listFiles().orEmpty()
            .filter { SegmentInfo.parse(it.name, 0) == null && it.lastModified() < createdMs }
            .forEach(File::delete)
    }

    // shortcut: the track lives in memory, a clip saved after a crash has no subtitles for the time before it
    fun addTrackPoint(point: TrackPoint) {
        synchronized(track) {
            track.addLast(point)
            if (track.size > MAX_TRACK_POINTS) track.removeFirst()
        }
    }

    private fun segments(): List<SegmentInfo> =
        bufferDir.listFiles().orEmpty().mapNotNull { SegmentInfo.parse(it.name, it.length()) }

    fun bufferedSeconds(): Int = (segments().sumOf { it.durationMs } / 1_000).toInt()

    fun prune(bufferMinutes: Int) {
        DashcamBufferPolicy.segmentsToPrune(segments(), bufferMinutes * 60_000L)
            .forEach { File(bufferDir, it.fileName).delete() }
    }

    /**
     * Joins the buffer into a video in Movies/RadarWatch, or into more of them when the resolution changed meanwhile.
     * Returns their names, or null when nothing was saved.
     */
    fun exportClip(bufferMinutes: Int): String? {
        val chosen = DashcamBufferPolicy.selectClipSegments(segments(), bufferMinutes * 60_000L)
        if (chosen.isEmpty()) return null
        if (baseDir.usableSpace < chosen.sumOf { it.sizeBytes } + RESERVE_BYTES) {
            Log.w(TAG, "Not enough space for a dashcam clip")
            return null
        }
        val readable = chosen.map { it to readFormats(File(bufferDir, it.fileName)) }.filter { (_, formats) -> formats.video != null }
        return readable.groupBy { (_, formats) -> size(formats.video!!) }.values.mapNotNull(::exportJoined)
            .joinToString(", ").ifEmpty { null }
    }

    private fun exportJoined(chosen: List<Pair<SegmentInfo, Formats>>): String? {
        val name = "RadarWatch_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(chosen.first().first.startMs))
        val spans = try {
            if (Build.VERSION.SDK_INT >= 29) {
                writeToGallery("$name.mp4", "video/mp4", MediaStore.Video.Media.EXTERNAL_CONTENT_URI) { uri ->
                    val file = context.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("Cannot open $uri")
                    file.use { join(chosen, MediaMuxer(it.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)) }
                }
            } else {
                join(chosen, MediaMuxer(File(savedDir, "$name.mp4").path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4))
            }
        } catch (e: IOException) {
            Log.e(TAG, "Saving dashcam clip $name failed", e)
            return null
        } catch (e: IllegalStateException) { // Thrown by the muxer and by the gallery for a duplicate name.
            Log.e(TAG, "Saving dashcam clip $name failed", e)
            return null
        }
        saveSubtitles(name, clipSubtitles(spans, synchronized(track) { track.toList() }))
        return "$name.mp4"
    }

    private fun saveSubtitles(name: String, text: String) {
        if (text.isEmpty()) return
        try {
            // Older versions do not let subtitles into the Movies folder.
            if (Build.VERSION.SDK_INT >= 30) {
                val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                writeToGallery("$name.srt", "application/x-subrip", files) { uri ->
                    val out = context.contentResolver.openOutputStream(uri) ?: throw IOException("Cannot open $uri")
                    out.use { it.write(text.toByteArray()) }
                }
            } else {
                File(savedDir, "$name.srt").writeText(text)
            }
        } catch (e: IOException) {
            Log.w(TAG, "Subtitles for $name were not saved", e)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Subtitles for $name were not saved", e)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The gallery refused subtitles for $name", e)
        }
    }

    /** Hides the file from other apps until [write] has finished and removes it when that fails. */
    private fun <T> writeToGallery(name: String, mime: String, collection: Uri, write: (Uri) -> T): T {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/RadarWatch")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("The gallery refused $name")
        var done = false
        try {
            val result = write(uri)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            done = true
            return result
        } finally {
            if (!done) resolver.delete(uri, null, null)
        }
    }

    /** Copies samples without re-encoding, keeping the original camera timing. Releases [muxer]. */
    private fun join(segments: List<Pair<SegmentInfo, Formats>>, muxer: MediaMuxer): List<ClipSpan> {
        val spans = mutableListOf<ClipSpan>()
        try {
            val newest = segments.last().second.video ?: throw IOException("No segment is readable")
            val videoTrack = muxer.addTrack(newest)
            val audioTrack = segments.firstNotNullOfOrNull { (_, formats) -> formats.audio }?.let(muxer::addTrack)
            muxer.setOrientationHint(
                DashcamBufferPolicy.clipRotation(segments.map { (segment, formats) -> rotation(formats.video) to segment.durationMs }),
            )
            synchronized(track) { track.lastOrNull() }?.let { muxer.setLocation(it.lat.toFloat(), it.lon.toFloat()) }
            muxer.start()

            val buffer = ByteBuffer.allocateDirect(MAX_SAMPLE_BYTES)
            val info = MediaCodec.BufferInfo()
            var shiftUs = -segments.first().first.basePtsUs
            var endUs = 0L
            for ((segment, format) in segments) {
                // Recording was interrupted (parking, reboot): continue right after the previous file.
                if (segment.basePtsUs + shiftUs - endUs !in -JOIN_TOLERANCE_US..JOIN_TOLERANCE_US) {
                    shiftUs = endUs + FRAME_US - segment.basePtsUs
                }
                val offsetUs = segment.basePtsUs + shiftUs
                spans += ClipSpan(segment.startMs, segment.durationMs, offsetUs / 1_000)
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(File(bufferDir, segment.fileName).path)
                    for (index in 0 until extractor.trackCount) extractor.selectTrack(index)
                    while (true) {
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) break
                        val key = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        info.set(0, size, offsetUs + extractor.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        val target = if (extractor.sampleTrackIndex == format.videoIndex) videoTrack else audioTrack
                        if (target != null) muxer.writeSampleData(target, buffer, info)
                        endUs = maxOf(endUs, info.presentationTimeUs)
                        extractor.advance()
                    }
                } finally {
                    extractor.release()
                }
            }
            muxer.stop()
        } finally {
            muxer.release()
        }
        return spans
    }

    private class Formats(val videoIndex: Int, val video: MediaFormat?, val audio: MediaFormat?)

    private fun readFormats(file: File): Formats {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val formats = (0 until extractor.trackCount).map(extractor::getTrackFormat)
            fun index(type: String) = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith(type) }
            val videoIndex = index("video/")
            return Formats(videoIndex, formats.getOrNull(videoIndex), formats.getOrNull(index("audio/")))
        } catch (e: IOException) {
            Log.w(TAG, "Skipping unreadable dashcam file ${file.name}", e)
            return Formats(-1, null, null)
        } finally {
            extractor.release()
        }
    }

    private fun size(video: MediaFormat): Pair<Int, Int> = video.getInteger(MediaFormat.KEY_WIDTH) to video.getInteger(MediaFormat.KEY_HEIGHT)

    private fun rotation(video: MediaFormat?): Int =
        if (video?.containsKey(MediaFormat.KEY_ROTATION) == true) video.getInteger(MediaFormat.KEY_ROTATION) else 0

    private companion object {
        const val TAG = "RadarWatch"
        const val MIN_FREE_BYTES = 1_500L * 1024 * 1024
        const val RESERVE_BYTES = 200L * 1024 * 1024
        const val MAX_SAMPLE_BYTES = 4 * 1024 * 1024
        const val MAX_TRACK_POINTS = 600
        const val JOIN_TOLERANCE_US = 1_000_000L
        const val FRAME_US = 1_000_000L / DashcamEncoder.FPS
    }
}
