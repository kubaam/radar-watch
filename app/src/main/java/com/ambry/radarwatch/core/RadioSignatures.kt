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
    private const val NAMES = "gatso|jenoptik|traffipax|vitronic|poliscan|unicam|ramer ?\\d|redflex|truvelo"
    private val name = Regex(NAMES, RegexOption.IGNORE_CASE)
    private val mac = Regex("(?:[0-9a-f]{2}:){5}[0-9a-f]{2}", RegexOption.IGNORE_CASE)
    private val network = Regex("(?:Beacon|Probe Response|Probe Request) \\(([^)]*)\\)")

    /** Extended regular expression for grep that lets through every frame worth looking at. */
    val framePattern: String =
        prefixes.keys.joinToString("|") { it.chunked(2).joinToString(":") } + "|\\((" + NAMES.replace("\\d", "[0-9]") + ")"

    /** Finds a maker in one line of `tcpdump -e` output, returning it with the transmitter's address. */
    fun matchFrame(line: String): Pair<String, String>? {
        val addresses = mac.findAll(line).map { it.value.lowercase() }.toList()
        addresses.firstNotNullOfOrNull { address -> match(address, null)?.let { return it to address } }
        val networkName = network.find(line)?.groupValues?.get(1)
        return match("", networkName)?.let { it to (addresses.firstOrNull() ?: "?") }
    }

    fun match(mac: String, broadcastName: String?): String? {
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        prefixes.entries.firstOrNull { hex.startsWith(it.key) }?.let { return it.value }
        return broadcastName?.let { name.find(it)?.value }
    }
}
