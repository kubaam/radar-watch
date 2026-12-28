package com.ambry.radarwatch.service

import android.content.ContentValues
import android.content.Context
import android.content.ContentUris
import android.os.ParcelFileDescriptor
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.UserManager
import android.provider.MediaStore
import android.util.Log
import com.ambry.radarwatch.core.ClipSpan
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.SegmentInfo
import com.ambry.radarwatch.core.TrackPoint
import com.ambry.radarwatch.core.clipSubtitles
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The rolling buffer on disk and saving it as one clip. The buffer lies in storage that is readable right after a
 * reboot, so a phone turned on by the car records without being unlocked. The gallery opens only with the first
 * unlock, clips saved earlier or refused by it wait in [waitingDir].
 */
class DashcamStorage(private val context: Context) {
    private val baseDir = File(context.createDeviceProtectedStorageContext().noBackupFilesDir, "dashcam")
    val bufferDir: File by lazy { File(baseDir, "buffer").apply { mkdirs() } }
    private val waitingDir: File by lazy { File(baseDir, "waiting").apply { mkdirs() } }

    /** For Android versions that keep clips out of the gallery. */
    private val savedDir: File by lazy {
        File(context.getExternalFilesDir("dashcam") ?: File(context.filesDir, "dashcam"), "saved").apply { mkdirs() }
    }

    /** Lies on the disk while a clip waits to be saved, so that it gets saved even after a crash. */
    private val pendingMark: File by lazy { File(baseDir, "pending") }
    private val createdMs = System.currentTimeMillis()
    private val track = ArrayDeque<TrackPoint>()

    fun isUnlocked(): Boolean = context.getSystemService(UserManager::class.java).isUserUnlocked

    /** Moves clips saved before the first unlock to where the user looks for them. False when some could not be moved. */
    fun publishWaiting(): Boolean {
        // Versions up to 1.6.0 had the buffer here.
        context.getExternalFilesDir("dashcam")?.let { File(it, "buffer").deleteRecursively() }
        for (file in waitingDir.listFiles().orEmpty()) {
            try {
                val video = file.extension == "mp4"
                if (Build.VERSION.SDK_INT >= if (video) 29 else 30) {
                    val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    writeToGallery(file.name, if (video) "video/mp4" else "application/x-subrip", collection) { uri ->
                        val out = context.contentResolver.openOutputStream(uri) ?: throw IOException("Cannot open $uri")
                        out.use { target -> file.inputStream().use { it.copyTo(target) } }
                    }
                } else {
                    file.copyTo(File(savedDir, file.name), overwrite = true)
                }
                file.delete()
            } catch (e: IOException) {
                Log.e(TAG, "${file.name} stays hidden for now", e)
            } catch (e: IllegalStateException) {
                Log.e(TAG, "${file.name} stays hidden for now", e)
            } catch (e: IllegalArgumentException) { // Right after the unlock the gallery may not have its storage yet.
                Log.e(TAG, "${file.name} stays hidden for now", e)
            }
        }
        return !hasWaiting()
    }

    /** Pieces of clips coming from the dash phone. */
    val incomingDir: File by lazy { File(baseDir, "incoming").apply { mkdirs() } }

    /** Moves a downloaded clip among those of this phone. */
    fun keepReceived(file: File): Boolean {
        if (!file.renameTo(File(waitingDir, file.name))) return false
        if (isUnlocked()) publishWaiting()
        return true
    }

    fun hasRoomFor(bytes: Long): Boolean = baseDir.usableSpace > bytes * 2 + RESERVE_BYTES

    /** The second one exists only after the first unlock, and asking for it earlier would remember a wrong place. */
    private fun clipDirs(): List<File> = if (isUnlocked()) listOf(waitingDir, savedDir) else listOf(waitingDir)

    /** Saved clips and their subtitles, the newest first. Those hidden before the first unlock are among them. */
    fun savedClips(): List<Offer> {
        val now = System.currentTimeMillis()
        // The muxer writes right into the final file.
        val files = clipDirs().flatMap { it.listFiles().orEmpty().toList() }
            .filter { isClip(it.name) && now - it.lastModified() > STILL_WRITTEN_MS }.map { Offer(it.name, it.length()) }
        return (files + galleryClips().map { (name, clip) -> Offer(name, clip.second) }).distinctBy { it.name }.sortedByDescending { it.name }
    }

    private fun galleryClips(): Map<String, Pair<Uri, Long>> {
        if (Build.VERSION.SDK_INT < 29 || !isUnlocked()) return emptyMap()
        val clips = HashMap<String, Pair<Uri, Long>>()
        try {
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE)
            context.contentResolver.query(
                collection, columns, "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
                arrayOf("${Environment.DIRECTORY_MOVIES}/RadarWatch/"), null,
            )?.use {
                while (it.moveToNext()) {
                    val name = it.getString(1) ?: continue
                    if (isClip(name)) clips[name] = ContentUris.withAppendedId(collection, it.getLong(0)) to it.getLong(2)
                }
            }
        } catch (e: IllegalArgumentException) { // Right after the unlock the gallery may not have its storage yet.
            Log.w(TAG, "The gallery does not list clips", e)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "The gallery does not list clips", e)
        }
        return clips
    }

    /** Up to [max] bytes of a saved clip from [at]. Empty when it is gone. */
    fun readClip(name: String, at: Long, max: Int): ByteArray {
        if (!isClip(name)) return ByteArray(0)
        return try {
            val file = clipDirs().map { File(it, name) }.firstOrNull(File::exists)
            if (file != null) return readPart(file, at, max)
            val uri = galleryClips()[name]?.first ?: return ByteArray(0)
            val clip = context.contentResolver.openFileDescriptor(uri, "r") ?: return ByteArray(0)
            ParcelFileDescriptor.AutoCloseInputStream(clip).use { input ->
                input.channel.position(at)
                val buffer = ByteArray(max)
                var size = 0
                while (size < max) {
                    val read = input.read(buffer, size, max - size)
                    if (read < 0) break
                    size += read
                }
                buffer.copyOf(size)
            }
        } catch (e: IOException) {
            Log.w(TAG, "$name cannot be read: ${e.message}")
            ByteArray(0)
        } catch (e: SecurityException) {
            Log.w(TAG, "$name cannot be read: ${e.message}")
            ByteArray(0)
        }
    }

    fun hasWaiting(): Boolean = !waitingDir.listFiles().isNullOrEmpty()

    fun hasSpace(): Boolean = bufferDir.usableSpace > MIN_FREE_BYTES

    fun markPending() {
        try {
            FileOutputStream(pendingMark).use { it.fd.sync() }
        } catch (e: IOException) {
            Log.w(TAG, "The clip would not survive a restart", e)
        }
    }

    /** Makes sure that a finished segment survives a sudden loss of power. */
    fun sync(segment: File) {
        try {
            FileInputStream(segment).use { it.fd.sync() }
        } catch (e: IOException) {
            Log.w(TAG, "${segment.name} may not survive a loss of power", e)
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
        val start = "RadarWatch_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(chosen.first().first.startMs))
        // Two clips saved soon after each other begin with the same segment. The gallery numbers them by itself.
        val name = generateSequence(0) { it + 1 }.map { if (it == 0) start else "$start ($it)" }
            .first { free -> clipDirs().none { File(it, "$free.mp4").exists() } }
        val waiting = File(waitingDir, "$name.mp4")
        var waits = !isUnlocked()
        fun joinInto(file: File) = join(chosen, MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4))
        val spans = try {
            if (waits) {
                joinInto(waiting)
            } else if (Build.VERSION.SDK_INT >= 29) {
                try {
                    writeToGallery("$name.mp4", "video/mp4", MediaStore.Video.Media.EXTERNAL_CONTENT_URI) { uri ->
                        val clip = context.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("Cannot open $uri")
                        clip.use { join(chosen, MediaMuxer(it.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)) }
                    }
                } catch (e: IllegalArgumentException) {
                    // Right after the unlock the gallery may not have its storage yet, and the buffer is soon overwritten.
                    Log.w(TAG, "The gallery refused dashcam clip $name, it waits", e)
                    waits = true
                    joinInto(waiting)
                }
            } else {
                joinInto(File(savedDir, "$name.mp4"))
            }
        } catch (e: IOException) {
            Log.e(TAG, "Saving dashcam clip $name failed", e)
            if (waits) waiting.delete()
            return null
        } catch (e: IllegalStateException) { // Thrown by the muxer and by the gallery for a duplicate name.
            Log.e(TAG, "Saving dashcam clip $name failed", e)
            if (waits) waiting.delete()
            return null
        } catch (e: IllegalArgumentException) { // Thrown by the muxer for a format it does not take.
            Log.e(TAG, "Saving dashcam clip $name failed", e)
            if (waits) waiting.delete()
            return null
        }
        saveSubtitles(name, waits, clipSubtitles(spans, synchronized(track) { track.toList() }))
        return "$name.mp4"
    }

    private fun saveSubtitles(name: String, waits: Boolean, text: String) {
        if (text.isEmpty()) return
        try {
            // Older versions do not let subtitles into the Movies folder.
            if (Build.VERSION.SDK_INT >= 30 && !waits) {
                val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                writeToGallery("$name.srt", "application/x-subrip", files) { uri ->
                    val out = context.contentResolver.openOutputStream(uri) ?: throw IOException("Cannot open $uri")
                    out.use { it.write(text.toByteArray()) }
                }
            } else {
                File(if (waits) waitingDir else savedDir, "$name.srt").writeText(text)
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
        const val STILL_WRITTEN_MS = 15_000L
        const val RESERVE_BYTES = 200L * 1024 * 1024
        const val MAX_SAMPLE_BYTES = 4 * 1024 * 1024
        const val MAX_TRACK_POINTS = 600
        const val JOIN_TOLERANCE_US = 1_000_000L
        const val FRAME_US = 1_000_000L / DashcamEncoder.FPS
    }
}
