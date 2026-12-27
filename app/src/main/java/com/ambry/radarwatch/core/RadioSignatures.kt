package com.ambry.radarwatch.core

/** Matches Wi-Fi and Bluetooth transmitters against makers of speed-enforcement and police equipment. */
object RadioSignatures {
    /** MAC prefixes from the IEEE registry (standards-oui.ieee.org), read 2026-12-23. Only makers of nothing else. */
    private val prefixes = mapOf(
        "48E3C3" to "Jenoptik",
        "00044C" to "Jenoptik",
        "001829" to "Gatsometer",
        "00307E" to "Redflex",
        "DC4A9E6" to "Tattile",
        "001D4D" to "Adaptive Recognition",
        "D096864" to "Houston Radar",
        "70B3D5D1E" to "Houston Radar",
        "001BC5027" to "Camea",
        "986D356" to "Vitronic",
        "00229F" to "Sensys",
        "6C1811" to "Decatur",
        "58E876C" to "Kustom Signals",
        "1C8259D" to "Stalker",
        "0025DF" to "Axon",
        "0023BD" to "Digital Ally",
        "001D96" to "WatchGuard Video",
        "48468D" to "Zepcam",
        "50FF990" to "Simicon",
        "04C3E69" to "Ekin",
    )

    /** Cameras that officers wear or have in the car, so where they are, the police are. */
    private val police = setOf("Axon", "Digital Ally", "WatchGuard Video", "Zepcam")

    fun isPolice(maker: String): Boolean = maker in police

    private const val NAMES = "gatso|camea|jenoptik|traffipax|vitronic|poliscan|unicam|ramer ?\\d|redflex|truvelo|multanova|leivtec|traffistar|trucam|velocar|simicon"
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

    private val strength = Regex("(-\\d{1,3})dBm")

    /** Signal strength in one line of `tcpdump -e` output. */
    fun frameStrength(line: String): Int? = strength.find(line)?.groupValues?.get(1)?.toInt()

    fun match(mac: String, broadcastName: String?): String? {
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        prefixes.entries.firstOrNull { hex.startsWith(it.key) }?.let { return it.value }
        return broadcastName?.let { name.find(it)?.value }
    }
}
