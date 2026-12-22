package com.ambry.radarwatch.core

/** Matches Wi-Fi and Bluetooth transmitters against makers of speed-enforcement equipment. */
object RadioSignatures {
    /** MAC prefixes from the IEEE registry (standards-oui.ieee.org), read 2026-12-22. */
    private val prefixes = mapOf(
        "48E3C3" to "Jenoptik",
        "00044C" to "Jenoptik",
        "001829" to "Gatsometer",
        "00307E" to "Redflex",
        "DC4A9E6" to "Tattile",
        "001D4D" to "Adaptive Recognition",
        "D096864" to "Houston Radar",
    )
    private val name = Regex("gatso|jenoptik|traffipax|vitronic|poliscan|unicam|ramer ?\\d|redflex|truvelo", RegexOption.IGNORE_CASE)

    fun match(mac: String, broadcastName: String?): String? {
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        prefixes.entries.firstOrNull { hex.startsWith(it.key) }?.let { return it.value }
        return broadcastName?.let { name.find(it)?.value }
    }
}
