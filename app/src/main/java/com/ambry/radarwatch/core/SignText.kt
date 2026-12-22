package com.ambry.radarwatch.core

import java.text.Normalizer

/** Recognises speed-enforcement road signs in OCR output. */
object SignText {
    private val patterns = listOf(
        Regex("MEREN[I1L]\\s*RYCH"),
        Regex("USEKOVE\\s*MEREN"),
        Regex("MERANIE\\s*RYCH"),
        Regex("\\bRADAR(OVA)?\\b"),
        Regex("RADARKONTROLLE"),
        Regex("KONTROLA\\s*PREDKOSCI"),
        Regex("SPEED\\s*CAMERA"),
    )

    fun isEnforcementSign(text: String): Boolean {
        val plain = Normalizer.normalize(text.uppercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("\\s+"), " ")
        return patterns.any { it.containsMatchIn(plain) }
    }
}
