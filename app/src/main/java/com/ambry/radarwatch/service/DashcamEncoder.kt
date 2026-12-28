package com.ambry.radarwatch.service

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import com.ambry.radarwatch.core.DashcamBufferPolicy
import com.ambry.radarwatch.core.SegmentInfo
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Encodes camera frames drawn on [surface] in hardware and cuts the stream into short MP4 files at
 * key frames, so no frame is lost between two files.
 */
class DashcamEncoder(
    size: Size,
    withAudio: Boolean,
    private val dir: File,
    /** Clockwise rotation that puts the picture upright. */
    private val rotation: () -> Int,
    /** Gets every finished file, except for the rest at the end, which proves nothing about a camera that stopped sending. */
    private val onSegment: (File) -> Unit,
    private val onError: () -> Unit,
) {
    private val worker = HandlerThread("dashcam").apply { start() }
    private val handler = Handler(worker.looper)
    private val video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)

    // Touched only on the worker thread.
    private var videoFormat: MediaFormat? = null
    private var audioFormat: MediaFormat? = null
    private var segment: Segment? = null
    private var firstPtsUs = -1L
    private var clockOffsetUs: Long? = null
    private val rollCallbacks = mutableListOf<() -> Unit>()
    private var failed = false
    private var closed = false

    @Volatile private var recordAudio = withAudio

    val surface: Surface

    init {
        try {
            video.setCallback(VideoCallback(), handler)
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, if (size.height >= 1080) 10_000_000 else 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            video.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = video.createInputSurface()
            video.start()
        } catch (e: IllegalStateException) { // MediaCodec.CodecException is one too.
            video.release()
            worker.quit()
            throw e
        }
        if (withAudio) thread(name = "dashcam-audio") { runAudio() }
    }

    /** Finishes the current file at the next key frame and then calls [done]. Recording goes on. */
    fun roll(done: () -> Unit) {
        val posted = handler.post {
            if (segment == null) {
                done()
            } else {
                rollCallbacks += done
                // The camera may have stalled, for example when another app took it. A later request has its own time.
                handler.postDelayed({ if (done in rollCallbacks) closeSegment() }, ROLL_TIMEOUT_MS)
            }
        }
        if (!posted) done()
    }

    /** Call only after the camera has let go of [surface]. */
    fun stop() {
        recordAudio = false
        handler.post {
            closed = true
            closeSegment()
            try {
                video.stop()
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Video encoder had already failed", e)
            }
            video.release()
            surface.release()
            worker.quitSafely()
        }
    }

    private inner class VideoCallback : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
            videoFormat = format
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (closed || failed) return
            try {
                val data = codec.getOutputBuffer(index)
                val isFrame = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                if (data != null && isFrame) onVideo(data, info)
                codec.releaseOutputBuffer(index, false)
            } catch (e: IOException) {
                fail(e)
            } catch (e: IllegalStateException) {
                fail(e)
            }
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) = fail(e)
    }

    private fun fail(e: Exception) {
        if (failed || closed) return
        failed = true
        Log.e(TAG, "Dashcam encoder failed", e)
        onError()
    }

    private fun onVideo(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        val pts = info.presentationTimeUs
        if (firstPtsUs < 0) firstPtsUs = pts
        if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) {
            val current = segment
            if (current != null && (rollCallbacks.isNotEmpty() || pts - current.basePtsUs >= SEGMENT_US)) closeSegment()
            // Tracks cannot be added to a running file, so give the microphone a moment to start.
            val waitForAudio = recordAudio && audioFormat == null && pts - firstPtsUs < AUDIO_WAIT_US
            if (segment == null && !waitForAudio) segment = Segment(pts)
        }
        segment?.writeVideo(data, info)
    }

    private fun closeSegment() {
        val finished = segment?.close()
        segment = null
        val waiting = rollCallbacks.toList()
        rollCallbacks.clear()
        waiting.forEach { it() }
        if (!closed) finished?.let(onSegment)
    }

    private inner class Segment(videoPtsUs: Long) {
        private val startMs = DashcamBufferPolicy.nextStartMs(
            dir.listFiles().orEmpty().mapNotNull { SegmentInfo.parse(it.name, 0) }, System.currentTimeMillis(),
        )
        private val part = File(dir, "$startMs.part")
        private val muxer = MediaMuxer(part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val videoTrack: Int
        private val audioTrack: Int?

        /** Audio samples may be slightly older than the first frame. */
        var basePtsUs = videoPtsUs
            private set
        private var endPtsUs = videoPtsUs

        init {
            muxer.setOrientationHint(rotation())
            videoTrack = muxer.addTrack(checkNotNull(videoFormat) { "Encoder sent a frame before its format" })
            audioTrack = audioFormat?.let(muxer::addTrack)
            muxer.start()
        }

        fun writeVideo(data: ByteBuffer, info: MediaCodec.BufferInfo) = write(videoTrack, data, info)

        fun writeAudio(data: ByteBuffer, info: MediaCodec.BufferInfo) {
            audioTrack?.let { write(it, data, info) }
        }

        private fun write(track: Int, data: ByteBuffer, info: MediaCodec.BufferInfo) {
            muxer.writeSampleData(track, data, info)
            basePtsUs = minOf(basePtsUs, info.presentationTimeUs)
            endPtsUs = maxOf(endPtsUs, info.presentationTimeUs)
        }

        /** Returns the playable file, or null when there is none. */
        fun close(): File? {
            val finished = try {
                muxer.stop()
                true
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Dropping a dashcam file without usable samples", e)
                false
            } finally {
                muxer.release()
            }
            val info = SegmentInfo(startMs, basePtsUs, (endPtsUs - basePtsUs) / 1_000 + 1_000 / FPS)
            val file = File(dir, info.fileName)
            if (finished && part.renameTo(file)) return file
            part.delete()
            return null
        }
    }

    @SuppressLint("MissingPermission") // The service asks for sound only with the permission.
    private fun runAudio() {
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val microphone = AudioRecord(
            MediaRecorder.AudioSource.CAMCORDER, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, SAMPLE_RATE * FRAME_BYTES),
        )
        var codec: MediaCodec? = null
        try {
            check(microphone.state == AudioRecord.STATE_INITIALIZED) { "Microphone is not available" }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            microphone.startRecording()

            val timestamp = AudioTimestamp()
            val info = MediaCodec.BufferInfo()
            val pcm = ByteBuffer.allocateDirect(AUDIO_CHUNK_FRAMES * FRAME_BYTES)
            var frames = 0L
            var lastPtsUs = 0L
            while (recordAudio) {
                pcm.clear()
                val read = microphone.read(pcm, pcm.capacity())
                check(read >= 0) { "Microphone error $read" }
                val haveTime = microphone.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                val pts = if (haveTime) {
                    timestamp.nanoTime / 1_000 + (frames - timestamp.framePosition) * 1_000_000 / SAMPLE_RATE
                } else {
                    System.nanoTime() / 1_000 - read / FRAME_BYTES * 1_000_000L / SAMPLE_RATE
                }
                frames += read / FRAME_BYTES
                lastPtsUs = maxOf(lastPtsUs + 1, pts)
                val input = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (input >= 0) {
                    pcm.position(0).limit(read)
                    checkNotNull(codec.getInputBuffer(input)).put(pcm)
                    codec.queueInputBuffer(input, 0, read, lastPtsUs, 0)
                }
                drainAudio(codec, info)
            }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Recording goes on without sound", e)
        } catch (e: IOException) {
            Log.w(TAG, "Recording goes on without sound", e)
        } finally {
            recordAudio = false
            handler.post { audioFormat = null }
            microphone.release()
            codec?.release()
        }
    }

    private fun drainAudio(codec: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val format = codec.outputFormat
                handler.post { audioFormat = format }
            } else if (index >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val encoded = checkNotNull(codec.getOutputBuffer(index))
                    encoded.position(info.offset).limit(info.offset + info.size)
                    val copy = ByteBuffer.allocateDirect(info.size).put(encoded)
                    copy.flip()
                    val sample = MediaCodec.BufferInfo().apply { set(0, copy.limit(), info.presentationTimeUs, info.flags) }
                    handler.post { onAudio(copy, sample) }
                }
                codec.releaseOutputBuffer(index, false)
            } else {
                return
            }
        }
    }

    private fun onAudio(data: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (closed || failed) return
        info.presentationTimeUs += videoClockOffsetUs()
        try {
            segment?.writeAudio(data, info)
        } catch (e: IllegalStateException) {
            fail(e)
        }
    }

    /** Cameras stamp frames either with the monotonic clock, like the microphone, or with time since boot. */
    private fun videoClockOffsetUs(): Long {
        clockOffsetUs?.let { return it }
        if (firstPtsUs < 0) return 0
        val monotonic = System.nanoTime() / 1_000
        val boot = SystemClock.elapsedRealtimeNanos() / 1_000
        val offset = if (abs(boot - firstPtsUs) < abs(monotonic - firstPtsUs)) boot - monotonic else 0L
        clockOffsetUs = offset
        return offset
    }

    companion object {
        const val FPS = 30
        private const val TAG = "RadarWatch"
        private const val SEGMENT_US = DashcamBufferPolicy.SEGMENT_SECONDS * 1_000_000L
        private const val AUDIO_WAIT_US = 1_500_000L
        private const val ROLL_TIMEOUT_MS = 3_000L
        private const val SAMPLE_RATE = 48_000
        private const val FRAME_BYTES = 2
        private const val AUDIO_CHUNK_FRAMES = 1_024
        private const val CODEC_TIMEOUT_US = 10_000L
    }
}
