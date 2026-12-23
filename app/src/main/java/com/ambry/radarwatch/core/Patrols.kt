package com.ambry.radarwatch.core

import org.json.JSONException
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A patrol or a mobile radar that somebody of the group has just seen, or with [gone] the news that it left. */
data class Patrol(val kind: CameraKind, val lat: Double, val lon: Double, val atMs: Long, val gone: Boolean = false) {
    fun encode(): String = JSONObject().put("v", 1).put("kind", kind.name).put("lat", lat).put("lon", lon).put("gone", gone).toString()

    /** Any direction is warned about, because nobody knows which one is measured. */
    fun toCamera() = SpeedCamera(SOURCE_LIVE, "$lat,$lon", kind, lat, lon)

    companion object {
        const val SOURCE_LIVE = "live"

        /** Null for nonsense; [atMs] is the time of the server, which all phones share. */
        fun decode(text: String, atMs: Long): Patrol? = try {
            val json = JSONObject(text)
            val kind = if (json.getString("kind") == CameraKind.REPORTED.name) CameraKind.REPORTED else CameraKind.PATROL
            Patrol(kind, json.getDouble("lat"), json.getDouble("lon"), atMs, json.optBoolean("gone"))
                .takeIf { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
        } catch (e: JSONException) {
            null
        }
    }
}

/** Live patrols, only in memory: they are over in an hour. */
class PatrolBoard {
    private val patrols = mutableListOf<Patrol>()

    /** Returns whether it is a patrol that was not known yet. */
    fun add(patrol: Patrol, nowMs: Long): Boolean {
        expire(nowMs)
        if (nowMs - patrol.atMs > LIFE_MS) return false
        val same = patrols.filter { distanceMeters(it.lat, it.lon, patrol.lat, patrol.lon) < SAME_PLACE_METERS }
        if (patrol.gone) {
            patrols.removeAll(same.filter { it.atMs <= patrol.atMs })
            return false
        }
        // A confirmation prolongs the life but keeps the place, so that nobody is warned twice.
        val known = same.maxByOrNull { it.atMs }
        patrols.removeAll(same)
        patrols += known?.copy(atMs = maxOf(known.atMs, patrol.atMs)) ?: patrol
        if (patrols.size > MAX_PATROLS) patrols.remove(patrols.minBy { it.atMs })
        return known == null
    }

    fun find(cameraId: String): Patrol? = patrols.find { it.toCamera().id == cameraId }

    fun cameras(nowMs: Long): List<SpeedCamera> {
        expire(nowMs)
        return patrols.map { it.toCamera() }
    }

    private fun expire(nowMs: Long) {
        patrols.removeAll { nowMs - it.atMs > LIFE_MS }
    }

    companion object {
        const val LIFE_MS = 60 * 60_000L
        private const val SAME_PLACE_METERS = 120.0
        private const val MAX_PATROLS = 200
    }
}

/**
 * Secret shared by drivers who tell each other about patrols. The server that passes the messages on sees only an
 * unguessable channel name and encrypted text, both derived from the code, never the code or a position.
 */
class GroupCode private constructor(val text: String) {
    val channel: String = "rw" + hash("channel:$text").joinToString("") { "%02x".format(it) }.take(40)
    private val key = SecretKeySpec(hash("key:$text"), "AES")

    fun seal(message: String): String {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(iv + cipher.doFinal(message.toByteArray()))
    }

    /** Null when somebody without the code wrote it. */
    fun open(sealed: String): String? = try {
        val bytes = Base64.getUrlDecoder().decode(sealed)
        if (bytes.size <= IV_BYTES) null else {
            val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES)) }
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
        }
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: GeneralSecurityException) {
        null
    }

    companion object {
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private val FORMAT = Regex("""\bRW-[A-Za-z0-9_-]{22}(?![A-Za-z0-9_-])""")
        private val random = SecureRandom()

        fun create(): GroupCode =
            GroupCode("RW-" + Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16).also(random::nextBytes)))

        /** Finds the code also inside the whole message it was sent in. */
        fun parse(text: String): GroupCode? = FORMAT.find(text)?.let { GroupCode(it.value) }

        private fun hash(text: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
    }
}
