package com.ambry.radarwatch.service

import android.util.Log
import com.ambry.radarwatch.core.RadioSignatures
import java.io.IOException
import kotlin.concurrent.thread

/** Listens to all Wi-Fi frames in the air through monitor.sh. [start] and [stop] never block. [onEnded] comes only when it stops by itself. */
class WifiMonitor(
    private val onHit: (maker: String, mac: String, rssi: Int?) -> Unit,
    private val onUnsupported: () -> Unit,
    private val onEnded: () -> Unit,
) {
    @Volatile private var process: Process? = null
    @Volatile private var wanted = false
    private var refusals = 0

    @Synchronized
    fun start() {
        if (wanted) return
        wanted = true
        thread(name = "wifi-monitor") {
            val shell = RootOps.openWifiMonitor(RadioSignatures.framePattern) ?: return@thread onEnd(null)
            process = shell
            if (!wanted) end(shell)
            try {
                shell.inputStream.bufferedReader().forEachLine { line ->
                    if (line == "READY" || line == "UNSUPPORTED" || line == "BUSY") DebugLog.add("Wi-Fi capture: $line")
                    when (line) {
                        "READY" -> {
                            refusals = 0
                            Log.i(TAG, "Wi-Fi monitor running")
                        }
                        "UNSUPPORTED" -> onUnsupported()
                        // The driver may only have been busy, but a chip that refuses every time cannot do it.
                        "BUSY" -> if (++refusals >= MAX_REFUSALS) onUnsupported()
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
            onEnd(shell)
        }
    }

    @Synchronized
    private fun onEnd(shell: Process?) {
        if (!wanted || process !== shell) return
        process = null
        wanted = false
        onEnded()
    }

    @Synchronized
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
        const val MAX_REFUSALS = 3
    }
}
