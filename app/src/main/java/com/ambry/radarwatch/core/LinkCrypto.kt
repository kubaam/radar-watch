package com.ambry.radarwatch.core

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Ties two phones together over any network. The user copies it once from one screen to the other, so it is short; the
 * slow derivation makes up for that against somebody who records the traffic and tries all codes.
 */
class LinkCode private constructor(val text: String) {
    private val master: ByteArray by lazy {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(text.toCharArray(), "radar-watch-link".toByteArray(), 100_000, 256)).encoded
    }

    /** Lets the phones find each other on a network without telling the code. */
    val tag: String by lazy { "radar-watch " + Base64.getEncoder().encodeToString(mac("tag".toByteArray())) }

    /** Both phones contribute to the key, so nothing recorded earlier can be played again. */
    fun session(serverNonce: ByteArray, clientNonce: ByteArray, server: Boolean) =
        LinkSession(mac("session".toByteArray() + serverNonce + clientNonce), server)

    /** What the dash phone broadcasts in this [hour], so that nobody can follow it for longer. */
    fun beacon(hour: Long): ByteArray = mac("beacon $hour".toByteArray()).copyOf(8)

    private fun mac(data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(master, "HmacSHA256")) }.doFinal(data)

    companion object {
        /** Without the letters and digits that look alike. */
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val LENGTH = 10

        fun hourOf(timeMs: Long): Long = timeMs / 3_600_000

        fun create(): LinkCode {
            val random = SecureRandom()
            return format(String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] }))
        }

        /** Null for anything else, also for a Bluetooth address. Forgives small letters and missing or extra dashes. */
        fun parse(text: String): LinkCode? {
            val plain = text.uppercase().filterNot { it == '-' || it.isWhitespace() }
            return if (plain.length == LENGTH && plain.all { it in ALPHABET }) format(plain) else null
        }

        private fun format(plain: String) = LinkCode(plain.take(LENGTH / 2) + "-" + plain.drop(LENGTH / 2))
    }
}

/** Encrypts the lines of one connection. A line that was changed, repeated, left out or sent back does not open. */
class LinkSession(key: ByteArray, private val server: Boolean) {
    private val key = SecretKeySpec(key, "AES")
    private var sent = 0L
    private var received = 0L

    fun seal(line: String): String =
        Base64.getEncoder().encodeToString(cipher(Cipher.ENCRYPT_MODE, server, sent++).doFinal(line.toByteArray()))

    /** Throws [java.security.GeneralSecurityException] or [IllegalArgumentException] for a line that is not genuine. */
    fun open(sealed: String): String =
        String(cipher(Cipher.DECRYPT_MODE, !server, received++).doFinal(Base64.getDecoder().decode(sealed)))

    private fun cipher(mode: Int, fromServer: Boolean, number: Long): Cipher {
        val iv = ByteBuffer.allocate(12).putInt(if (fromServer) 1 else 2).putLong(number).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, iv)) }
    }
}
