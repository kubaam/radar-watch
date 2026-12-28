package com.ambry.radarwatch.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.ambry.radarwatch.R
import com.ambry.radarwatch.core.AlertLevel
import com.ambry.radarwatch.core.AlertType
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.SoundMode
import com.ambry.radarwatch.core.Texts
import com.ambry.radarwatch.core.Tone
import com.ambry.radarwatch.core.Units
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** Plays the bundled Czech voice prompts back to back, lowering other audio meanwhile. */
class Announcer(
    private val context: Context,
    private val volume: () -> Int,
    /** Plays from this phone even when a radio or headphones are connected to it. */
    private val ownSpeaker: () -> Boolean = { false },
    private val mode: () -> SoundMode,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val thread = HandlerThread("announcer").apply { start() }
    private val handler = Handler(thread.looper)

    /** Urgent prompts that have not started yet. */
    private val urgentWaiting = AtomicInteger()

    /** [tone] and [prompt] differ from the usual only for the end of something. */
    fun alert(type: AlertType, level: AlertLevel, tone: Tone = type.tone, prompt: Int? = voice(type), distanceMeters: Double? = null) =
        play(listOfNotNull(prompt), listOf(tone), level, distanceMeters?.let(::spoken), aboutCamera = type.kind?.isTraffic == false)

    fun voice(type: AlertType): Int? = when (type) {
        AlertType.RADIO -> R.raw.v_radio
        AlertType.SIGN -> R.raw.v_sign
        AlertType.SPEEDING -> R.raw.v_slow_down
        AlertType.GPS -> R.raw.v_gps_lost
        AlertType.DASHCAM -> null
        else -> type.kind?.let(::voice)
    }

    private fun voice(kind: CameraKind): Int? = when (kind) {
        CameraKind.SPOT, CameraKind.VARIABLE -> R.raw.v_radar
        CameraKind.SIGNAL -> R.raw.v_signal
        CameraKind.SECTION -> R.raw.v_section
        CameraKind.ZONE -> R.raw.v_zone
        CameraKind.REPORTED -> R.raw.v_reported
        CameraKind.PATROL -> R.raw.v_patrol
        // The melody says what it is.
        CameraKind.ACCIDENT, CameraKind.HAZARD, CameraKind.JAM, CameraKind.WORKS, CameraKind.CLOSED -> null
    }

    /** An [urgent] one goes before all that waits and cuts off whatever is not about a camera. */
    fun camera(kind: CameraKind, distanceMeters: Double, limitKph: Int?, speeding: Boolean, level: AlertLevel, urgent: Boolean) {
        val prompts = listOfNotNull(voice(kind)).toMutableList()
        val tone = AlertType.of(kind).tone
        LIMITS[limitKph?.let { Units.speed(it) }]?.let { prompts += it }
        if (speeding) prompts += R.raw.v_slow_down
        play(prompts, if (speeding) listOf(tone, Tone.SPEEDING) else listOf(tone), level, spoken(distanceMeters), !kind.isTraffic, urgent)
    }

    /** The recorded distances are in metres. */
    private fun spoken(distanceMeters: Double): Int? =
        if (Units.imperial) null else DISTANCES.minBy { abs(it.first - distanceMeters) }.second

    fun say(tone: Tone, vararg prompts: Int) = play(prompts.toList(), listOf(tone), AlertLevel.VOICE)

    fun release() {
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
    }

    /** The prompts of the chosen language, which may differ from that of the phone: res/raw is Czech, res/raw-en English. */
    fun voices(): Resources {
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(if (Texts.english) Locale.ENGLISH else Locale("cs"))
        return context.createConfigurationContext(configuration).resources
    }

    /** Prompts queue up, so [distance] is left out when it would no longer be true. */
    private fun play(
        prompts: List<Int>, tones: List<Tone>, level: AlertLevel, distance: Int? = null, aboutCamera: Boolean = false, urgent: Boolean = false,
    ) {
        val sound = if (level == AlertLevel.BEEP && mode() == SoundMode.VOICE) SoundMode.BEEP else mode()
        if (sound == SoundMode.SILENT || level == AlertLevel.CARD || level == AlertLevel.OFF) return
        val asked = SystemClock.elapsedRealtime()
        val speak = Runnable {
            if (urgent) urgentWaiting.decrementAndGet()
            val waited = SystemClock.elapsedRealtime() - asked
            if (waited > EXPIRED_MS) return@Runnable
            val spoken = if (distance == null || waited > STALE_MS) prompts else prompts.take(1) + distance + prompts.drop(1)
            val bluetooth = playsOverBluetooth()
            // A car radio falls asleep in silence and swallows the beginning of whatever wakes it up.
            val leadIn = ByteArray(if (bluetooth && !audio.isMusicActive) SAMPLE_RATE * 2 * LEAD_IN_MS / 1_000 else 0)
            // Nobody understands a voice that speaks over the other side of a call.
            val calling = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
            val signal = tones.fold(ByteArray(0)) { all, tone -> all + tone.pcm(SAMPLE_RATE) + ByteArray(SAMPLE_RATE / 10 * 2) }
            val pcm = leadIn + if (sound == SoundMode.BEEP || calling) {
                signal
            } else {
                signal + spoken.map { id -> voices().openRawResource(id).use { it.readBytes() } }
                    .fold(ByteArray(0)) { all, part -> all + part }
            }
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(ATTRIBUTES).build()
            audio.requestAudioFocus(focus)
            try {
                writeAndWait(pcm, if (bluetooth) BLUETOOTH_DELAY_MS else SPEAKER_DELAY_MS, givesWay = !aboutCamera)
            } finally {
                audio.abandonAudioFocusRequest(focus)
            }
        }
        if (urgent) {
            urgentWaiting.incrementAndGet()
            handler.postAtFrontOfQueue(speak)
        } else {
            handler.post(speak)
        }
    }

    /** Without a way to ask for the output of navigation prompts, any connected Bluetooth sound is taken for it. */
    private fun playsOverBluetooth(): Boolean {
        if (ownSpeaker()) return false
        val outputs = if (Build.VERSION.SDK_INT >= 33) audio.getAudioDevicesForAttributes(ATTRIBUTES)
        else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        return outputs.any { it.type in BLUETOOTH_OUTPUTS }
    }

    /**
     * [delayMs] is how much longer than the phone thinks the last word is on its way to the speaker. What [givesWay] is
     * cut off by an urgent prompt.
     */
    private fun writeAndWait(pcm: ByteArray, delayMs: Long, givesWay: Boolean) {
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(ATTRIBUTES)
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setBufferSizeInBytes(pcm.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        } catch (e: UnsupportedOperationException) {
            Log.e(TAG, "Cannot open audio output for ${pcm.size} bytes", e)
            return
        }
        try {
            track.write(pcm, 0, pcm.size)
            track.setVolume(volume() / 100f)
            if (ownSpeaker()) {
                track.preferredDevice = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).find { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            }
            track.play()
            val frames = pcm.size / 2
            val endsAt = SystemClock.elapsedRealtime() + frames * 1000L / SAMPLE_RATE
            while (SystemClock.elapsedRealtime() < endsAt) {
                if (givesWay && urgentWaiting.get() > 0) return
                Thread.sleep(20)
            }
            // The output may have opened late, and releasing the track would cut the end off.
            val deadline = SystemClock.elapsedRealtime() + MAX_LATE_MS
            while (track.playbackHeadPosition < frames && SystemClock.elapsedRealtime() < deadline) Thread.sleep(20)
            Thread.sleep(delayMs)
        } finally {
            track.release()
        }
    }

    private companion object {
        const val TAG = "RadarWatch"
        const val SAMPLE_RATE = 22_050
        const val STALE_MS = 2_000L
        const val EXPIRED_MS = 15_000L
        const val LEAD_IN_MS = 500
        const val SPEAKER_DELAY_MS = 150L
        const val BLUETOOTH_DELAY_MS = 400L
        const val MAX_LATE_MS = 1_000L

        @SuppressLint("InlinedApi") // Older versions just never report the two newer types.
        val BLUETOOTH_OUTPUTS = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val DISTANCES = listOf(
            1000 to R.raw.v_d1000, 700 to R.raw.v_d700, 500 to R.raw.v_d500,
            300 to R.raw.v_d300, 200 to R.raw.v_d200, 100 to R.raw.v_d100,
        )
        val LIMITS = mapOf(
            20 to R.raw.v_l20, 30 to R.raw.v_l30, 40 to R.raw.v_l40, 50 to R.raw.v_l50,
            60 to R.raw.v_l60, 70 to R.raw.v_l70, 80 to R.raw.v_l80, 90 to R.raw.v_l90,
            100 to R.raw.v_l100, 110 to R.raw.v_l110, 120 to R.raw.v_l120, 130 to R.raw.v_l130,
        )
    }
}
