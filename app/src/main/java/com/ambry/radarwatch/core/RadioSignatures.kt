package com.ambry.radarwatch.core

/** [id] stays the same while the address changes, when the broadcast tells it. */
data class Transmitter(val maker: String, val id: String)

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
        prefixes.keys.joinToString("|") { it.chunked(2).joinToString(":") } + "|\\((" + NAMES.replace("\\d", "[0-9]") + "|axon-|ab[234]-)"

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

    /**
     * Reads one Bluetooth LE broadcast. Body cameras change their address, but not what they send, so the content goes
     * first. The numbers are those of the Bluetooth SIG registry; the forms were seen in the field by the projects
     * RF Sentinel and all-cameras-are-beacons.
     */
    fun matchBroadcast(mac: String, name: String?, record: ByteArray): Transmitter? {
        var serial: String? = null
        var maker: String? = if (AXON_TAG in String(record, Charsets.ISO_8859_1)) AXON else null
        var at = 0
        while (at + 1 < record.size) {
            val length = record[at].toInt() and 0xFF
            if (length == 0 || at + length >= record.size) break
            val type = record[at + 1].toInt() and 0xFF
            val data = record.copyOfRange(at + 2, at + 1 + length)
            when (type) {
                0xFF -> if (data.size >= 2) when (data.number(0)) {
                    0x034D -> AXON_SERIAL.matchEntire(String(data, 2, data.size - 2, Charsets.ISO_8859_1).take(10))?.let {
                        maker = AXON
                        serial = it.groupValues[1]
                    }
                    0x04EC -> maker = maker ?: MOTOROLA
                }
                0x02, 0x03 -> for (i in 0 until data.size - 1 step 2) maker = maker ?: services[data.number(i)]
                0x16 -> if (data.size >= 2) maker = maker ?: services[data.number(0)]
            }
            at += length + 1
        }
        val found = maker ?: match(mac, name) ?: return null
        return Transmitter(found, serial ?: mac)
    }

    private fun ByteArray.number(at: Int): Int = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

    private const val AXON = "Axon"
    private const val AXON_TAG = "BWCDEVICE"
    private val AXON_SERIAL = Regex("\u0002([0-9A-Z]{9})")

    /** Also makes radios for shops and factories, so it does not mean the police. */
    private const val MOTOROLA = "Motorola Solutions"
    private val services = mapOf(0xFC81 to AXON, 0xFE6B to AXON, 0xFE6C to AXON, 0xFD8E to MOTOROLA, 0xFE04 to MOTOROLA)

    /** Networks that Axon cameras open for pairing with a phone. */
    private val axonNetwork = Regex("(?:AXON|AB[234])-.+")

    fun match(mac: String, broadcastName: String?): String? {
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        prefixes.entries.firstOrNull { hex.startsWith(it.key) }?.let { return it.value }
        return broadcastName?.let { if (axonNetwork.matches(it)) AXON else name.find(it)?.value }
    }
}
