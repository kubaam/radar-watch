package com.ambry.radarwatch.core

data class Network(val mac: String, val name: String, val rssi: Int?)

/** Puts together the networks that `iw scan` prints line by line. */
class SweepReader {
    private var mac: String? = null
    private var rssi: Int? = null

    /** A network once its name, the last of the lines that matter, has come. */
    fun onLine(line: String): Network? {
        BSS.find(line)?.let {
            mac = it.groupValues[1]
            rssi = null
            return null
        }
        val text = line.trim()
        if (text.startsWith("signal:")) rssi = text.removePrefix("signal:").trim().substringBefore(' ').toDoubleOrNull()?.toInt()
        if (!text.startsWith("SSID:")) return null
        val network = mac?.let { Network(it, text.removePrefix("SSID:").trim(), rssi) }
        mac = null
        return network
    }

    private companion object {
        val BSS = Regex("^BSS ((?:[0-9a-f]{2}:){5}[0-9a-f]{2})")
    }
}
