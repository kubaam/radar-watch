package com.ambry.radarwatch.service

import android.util.Log
import com.ambry.radarwatch.core.RadioSignatures
import java.io.IOException
import kotlin.concurrent.thread

/** Listens to all Wi-Fi frames in the air through monitor.sh. [start] and [stop] never block. */
class WifiMonitor(private val onHit: (maker: String, mac: String, rssi: Int?) -> Unit, private val onUnsupported: () -> Unit) {
    @Volatile private var process: Process? = null
    private var wanted = false

    fun start() {
        if (wanted) return
        wanted = true
        thread(name = "wifi-monitor") {
            val shell = RootOps.openWifiMonitor(RadioSignatures.framePattern) ?: return@thread
            process = shell
            if (!wanted) end(shell)
            try {
                shell.inputStream.bufferedReader().forEachLine { line ->
                    when (line) {
                        "READY" -> Log.i(TAG, "Wi-Fi monitor running")
                        "UNSUPPORTED" -> onUnsupported()
                        else -> RadioSignatures.matchFrame(line)?.let { (maker, mac) ->
                            // At the edge of the range frames come damaged. Without a strength one is not enough: the same address must come twice.
                            onHit(maker, mac, RadioSignatures.frameStrength(line).takeIf { "bad-fcs" !in line })
                        }
                    }
                }
            } catch (e: IOException) {
                Log.i(TAG, "Wi-Fi monitor closed: ${e.message}")
            }
            Log.i(TAG, "Wi-Fi monitor ended")
        }
    }

    fun stop() {
        if (!wanted) return
        wanted = false
        process?.let(::end)
        process = null
    }

    /** Only closes the input: the script needs a few seconds to restore normal Wi-Fi. */
    private fun end(shell: Process) {
        try {
            shell.outputStream.close()
        } catch (e: IOException) {
            Log.w(TAG, "Wi-Fi monitor was already gone: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "RadarWatch"
    }
}
