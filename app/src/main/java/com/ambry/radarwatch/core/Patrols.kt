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

/**
 * A patrol, a mobile radar or trouble in traffic that somebody of the group has just seen, or with [gone] the news that
 * it is over. [travelDeg] is the direction the driver was going.
 */
data class Patrol(
    val kind: CameraKind, val lat: Double, val lon: Double, val atMs: Long, val gone: Boolean = false, val travelDeg: Int? = null,
) {
    /** Versions up to 1.5 take every "kind" they do not know for a patrol, so traffic goes under a name they skip. */
    fun encode(): String = JSONObject().put("v", 1).put(if (kind.isTraffic) TRAFFIC_KEY else "kind", kind.name)
        .put("lat", lat).put("lon", lon).put("gone", gone).put("dir", travelDeg).toString()

    /**
     * A patrol counts in any direction, because nobody knows which one it measures. An accident or a queue concerns only
     * those who go the same way.
     */
    fun toCamera() = SpeedCamera(SOURCE_LIVE, if (kind.isTraffic) "$kind,$lat,$lon" else "$lat,$lon", kind, lat, lon, travelDeg = travelDeg.takeIf { kind.isTraffic })

    /** How long after the last report it is still believed. */
    val lifeMs: Long
        get() = when (kind) {
            CameraKind.JAM -> 30 * 60_000L
            CameraKind.WORKS, CameraKind.CLOSED -> LONGEST_LIFE_MS
            else -> PatrolBoard.LIFE_MS
        }

    companion object {
        const val SOURCE_LIVE = "live"
        const val LONGEST_LIFE_MS = 4 * 60 * 60_000L
        private const val TRAFFIC_KEY = "traffic"

        /** Null for nonsense; [atMs] is the time of the server, which all phones share. */
        fun decode(text: String, atMs: Long): Patrol? = try {
            val json = JSONObject(text)
            val kind = when {
                json.has(TRAFFIC_KEY) -> CameraKind.TRAFFIC.find { it.name == json.getString(TRAFFIC_KEY) }
                json.getString("kind") == CameraKind.REPORTED.name -> CameraKind.REPORTED
                else -> CameraKind.PATROL
            }
            kind?.let { Patrol(it, json.getDouble("lat"), json.getDouble("lon"), atMs, json.optBoolean("gone"), if (json.has("dir")) json.getInt("dir").mod(360) else null) }
                ?.takeIf { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
        } catch (e: JSONException) {
            null
        }
    }
}

/** Live reports, only in memory: most are over in an hour. */
class PatrolBoard {
    private val patrols = mutableListOf<Patrol>()

    /** What is over. The server repeats old messages after a dropout, and the report would come back. */
    private val ended = mutableListOf<Patrol>()

    /** Returns whether it is a patrol that was not known yet. */
    fun add(patrol: Patrol, nowMs: Long): Boolean {
        expire(nowMs)
        if (nowMs - patrol.atMs > patrol.lifeMs) return false
        val same = patrols.filter { it.isSameAs(patrol) }
        if (patrol.gone) {
            patrols.removeAll(same.filter { it.atMs <= patrol.atMs })
            ended += patrol
            if (ended.size > MAX_PATROLS) ended.removeAt(0)
            return false
        }
        if (ended.any { it.atMs >= patrol.atMs && it.isSameAs(patrol) }) return false
        // A confirmation prolongs the life but keeps the place, so that nobody is warned twice.
        val known = same.maxByOrNull { it.atMs }
        patrols.removeAll(same)
        patrols += known?.copy(atMs = maxOf(known.atMs, patrol.atMs), travelDeg = known.travelDeg ?: patrol.travelDeg) ?: patrol
        if (patrols.size > MAX_PATROLS) patrols.remove(patrols.minBy { it.atMs })
        return known == null
    }

    /**
     * Takes back a report that turned out to be in the wrong place, without blocking that place like one that is gone.
     * False when it is not here any more, or somebody has confirmed it since.
     */
    fun remove(patrol: Patrol): Boolean = patrols.remove(patrol)

    fun find(cameraId: String): Patrol? = patrols.find { it.toCamera().id == cameraId }

    fun cameras(nowMs: Long): List<SpeedCamera> {
        expire(nowMs)
        return patrols.map { it.toCamera() }
    }

    private fun expire(nowMs: Long) {
        patrols.removeAll { nowMs - it.atMs > it.lifeMs }
        ended.removeAll { nowMs - it.atMs > it.lifeMs }
    }

    /** A patrol may stand at an accident, and each has its own end. On a motorway the two directions are apart as well. */
    private fun Patrol.isSameAs(other: Patrol) = distanceMeters(lat, lon, other.lat, other.lon) < SAME_PLACE_METERS &&
        if (kind.isTraffic || other.kind.isTraffic) kind == other.kind && isSameWay(travelDeg, other.travelDeg) else true

    private fun isSameWay(one: Int?, other: Int?) = one == null || other == null || angleBetween(one.toDouble(), other.toDouble()) < 90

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
