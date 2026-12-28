package com.ambry.radarwatch.core

/** [id] stays the same while the address changes, when the broadcast tells it. */
data class Transmitter(val maker: String, val id: String)

/** Matches Wi-Fi and Bluetooth transmitters against makers of speed-enforcement and police equipment. */
object RadioSignatures {
    // Declared before the prefixes that use it.
    private const val MOTOROLA = "Motorola Solutions"

    /** Tattile has collected many small blocks over the years. Read from the registry on 2026-12-28. */
    private val tattile = listOf(
        "DC4A9E6", "0000A5", "002031", "0020B3", "004075", "00408E", "00604F", "008046", "009043", "00908B", "00A080",
        "0050C20BD", "0050C21F2", "0050C2261", "0050C228E", "0050C2364", "0050C2461", "0050C2528", "0050C2613",
        "0050C2739", "0050C27B7", "0050C28C7", "0050C29C1", "0050C2BE1", "0050C2D81", "0050C2E50", "0050C2F79",
        "40D855071", "40D855133",
        "70B3D50D6", "70B3D52CA", "70B3D52F6", "70B3D5323", "70B3D5412", "70B3D548B", "70B3D55C4", "70B3D5825", "70B3D5881", "70B3D58AA",
        "70B3D58F3", "70B3D5937", "70B3D5967", "70B3D5ACB", "70B3D5AF4", "70B3D5B21", "70B3D5C7F", "70B3D5EC5", "70B3D5EEF",
    )

    /** MAC prefixes from the IEEE registry (standards-oui.ieee.org), read 2026-12-23. Only makers of nothing else. */
    private val prefixes = mapOf(
        "48E3C3" to "Jenoptik",
        "00044C" to "Jenoptik",
        "0050C2823" to "Jenoptik", // Registered to Robot Visual Systems, its former name.
        "001829" to "Gatsometer",
        "00307E" to "Redflex",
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
        "D81F65" to "Axon", // The registry keeps the holder private, all-cameras-are-beacons found only Axon cameras there.
        "0023BD" to "Digital Ally",
        "001D96" to "WatchGuard Video",
        "48468D" to "Zepcam",
        "50FF990" to "Simicon",
        "04C3E69" to "Ekin",
        "C47C8D9" to "Airbus Tetrapol", // The Czech police network Pegas is a Tetrapol one.
        "28FD80C" to "Airbus Tetra",
        "001E96" to "Sepura",
        "000418" to "Teltronic",
        "000FE3" to "Damm",
        "6469BC" to "Hytera",
        "9C066E" to "Hytera",
        // The older blocks of Motorola belonged to makers of cameras on buildings, so they are left out.
        "4CCC34" to MOTOROLA,
        "10746F" to MOTOROLA,
        "9C862B" to MOTOROLA,
        "B8E28C" to MOTOROLA,
    ) + tattile.associateWith { "Tattile" }

    /** Cameras that officers wear or have in the car, so where they are, the police are. */
    private val police = setOf("Axon", "Digital Ally", "WatchGuard Video", "Zepcam")

    fun isPolice(maker: String): Boolean = maker in police

    private const val NAMES = "gatso|camea|jenoptik|traffipax|vitronic|poliscan|unicam|ramer ?\\d|redflex|truvelo|multanova|leivtec|traffistar|trucam|velocar|simicon"

    /** Kramer and Framer are not radars. Only here, because grep has no such condition. */
    private val name = Regex(NAMES.replace("ramer", "(?<![a-z])ramer"), RegexOption.IGNORE_CASE)
    private val mac = Regex("(?:[0-9a-f]{2}:){5}[0-9a-f]{2}", RegexOption.IGNORE_CASE)
    private val network = Regex("(?:Beacon|Probe Response|Probe Request) \\(([^)]*)\\)")

    /** Extended regular expression for grep that lets through every frame worth looking at. */
    val framePattern: String =
        prefixes.keys.joinToString("|") { it.chunked(2).joinToString(":") } + "|\\((" + NAMES.replace("\\d", "[0-9]") + "|axon-|ab[234]-)"

    /** Finds a maker in one line of `tcpdump -e` output, returning it with the transmitter's address. */
    fun matchFrame(line: String): Pair<String, String>? {
        val addresses = mac.findAll(line).map { it.value.lowercase() }.toList()
        addresses.firstNotNullOfOrNull { address -> match(address, null)?.let { return it to address } }
        val networkName = network.find(line)?.groupValues?.get(1) ?: return null
        // A device asking for a network calls everybody and often changes its own address, only the name tells it apart.
        val id = addresses.firstOrNull()?.takeIf { it != BROADCAST } ?: networkName
        return match("", networkName)?.let { it to id }
    }

    private const val BROADCAST = "ff:ff:ff:ff:ff:ff"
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
        var maker: String? = String(record, Charsets.ISO_8859_1).let { sent -> if (AXON_TAGS.any { it in sent }) AXON else null }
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
                0x16 -> if (data.size >= 2) {
                    maker = maker ?: services[data.number(0)]
                    // More cameras share one address here, so the serial number at the end has to tell them apart.
                    if (data.number(0) == 0xFE6B && data.size >= 2 + SERIAL_LENGTH) {
                        serial = serial ?: String(data, data.size - SERIAL_LENGTH, SERIAL_LENGTH, Charsets.ISO_8859_1).takeIf(SERIAL::matches)
                    }
                }
            }
            at += length + 1
        }
        val found = maker ?: match(mac, name) ?: return null
        return Transmitter(found, serial ?: mac)
    }

    private fun ByteArray.number(at: Int): Int = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

    private const val AXON = "Axon"

    /** Parts of the texts BWCDEVICE and METROPOLISDEVICE that stand for a service number, which travels from its last byte. */
    private val AXON_TAGS = listOf("BWCDEVICE", "ECIVEDCWB", "ECIVEDSILOPORTEM")
    private const val SERIAL_LENGTH = 9
    private val SERIAL = Regex("[0-9A-Z]{$SERIAL_LENGTH}")
    private val AXON_SERIAL = Regex("\u0002([0-9A-Z]{9})")

    /**
     * Radios of the police, but also of guards, shops and factories. They warn from the first broadcast all the same:
     * a police car coming the other way is close for a second or two only, so waiting for a strong signal misses it.
     */
    private val radios = setOf(MOTOROLA, "Airbus Tetrapol", "Airbus Tetra", "Sepura", "Teltronic", "Damm", "Hytera")

    fun isServiceRadio(maker: String): Boolean = maker in radios

    /** Apple, Microsoft, Samsung and Google: phones, watches, headphones and computers of people around. */
    private val consumer = setOf(0x004C, 0x0006, 0x0075, 0x00E0)
    private val consumerServices = setOf(0xFE9F, 0xFCF1, 0xFE2C, 0xFEF3, 0xFD5A, 0xFD6F)

    fun isConsumer(record: ByteArray): Boolean {
        var at = 0
        while (at + 3 < record.size) {
            val length = record[at].toInt() and 0xFF
            if (length == 0 || at + length >= record.size) return false
            if (length >= 3) when (record[at + 1].toInt() and 0xFF) {
                0xFF -> if (record.number(at + 2) in consumer) return true
                0x03, 0x16 -> if (record.number(at + 2) in consumerServices) return true
            }
            at += length + 1
        }
        return false
    }

    private val services = mapOf(0xFC81 to AXON, 0xFE6B to AXON, 0xFE6C to AXON, 0xFD8E to MOTOROLA, 0xFE04 to MOTOROLA)

    /** Networks that Axon cameras open for pairing with a phone. */
    private val axonNetwork = Regex("(?:AXON|AB[234])-.+")

    fun match(mac: String, broadcastName: String?): String? {
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        prefixes.entries.firstOrNull { hex.startsWith(it.key) }?.let { return it.value }
        return broadcastName?.let { if (axonNetwork.matches(it)) AXON else name.find(it)?.value }
    }
}
