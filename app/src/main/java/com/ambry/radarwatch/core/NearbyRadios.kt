package com.ambry.radarwatch.core

/**
 * Remembers what transmitted around the car in the last minutes. When the driver marks a patrol, the list goes to the
 * debug log, which is the only way to learn what equipment nobody has described yet sends.
 */
class NearbyRadios {
    private class Heard(val name: String?, val record: ByteArray?, var rssi: Int, var lastMs: Long)

    private val heard = HashMap<String, Heard>()

    @Synchronized
    fun onHeard(mac: String, name: String?, record: ByteArray?, rssi: Int, nowMs: Long) {
        val known = heard[mac]
        if (known != null) {
            known.rssi = if (nowMs - known.lastMs > KEEP_MS) rssi else maxOf(known.rssi, rssi)
            known.lastMs = nowMs
            return
        }
        // Phones, watches and headphones are no use and belong to strangers.
        if (record != null && RadioSignatures.isConsumer(record)) return
        if (heard.size >= MAX) heard.values.removeAll { nowMs - it.lastMs > KEEP_MS }
        if (heard.size >= MAX) heard.remove(heard.minBy { it.value.lastMs }.key)
        heard[mac] = Heard(name, record, rssi, nowMs)
    }

    /** The strongest first. */
    @Synchronized
    fun describe(nowMs: Long): List<String> = heard.entries
        .filter { (_, it) -> nowMs - it.lastMs <= KEEP_MS }
        .sortedByDescending { it.value.rssi }
        .take(MAX_LINES)
        .map { (mac, it) ->
            val kind = if (it.record == null) "Wi-Fi" else "BLE"
            val sent = it.record?.dropLastWhile { byte -> byte.toInt() == 0 }?.joinToString("") { byte -> "%02x".format(byte) }.orEmpty()
            "$kind $mac ${it.rssi} dBm ${it.name.orEmpty()} $sent".trim()
        }

    private companion object {
        const val KEEP_MS = 2 * 60_000L
        const val MAX = 1_000
        const val MAX_LINES = 60
    }
}
