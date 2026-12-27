package com.ambry.radarwatch.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.ambry.radarwatch.core.RadioSignatures
import com.ambry.radarwatch.core.SweepReader
import java.io.IOException
import kotlin.concurrent.thread

/** Listens for Wi-Fi and Bluetooth LE transmitters of enforcement equipment while driving. */
@SuppressLint("MissingPermission") // The service starts this only after checking the permissions.
class RadioScanner(private val context: Context, private val onHit: (maker: String, mac: String, rssi: Int?) -> Unit) {
    private val wifi = context.getSystemService(WifiManager::class.java)
    private val bluetooth = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var rootScanner: Process? = null
    private var ticks = 0

    private val bleCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val record = result.scanRecord ?: return
            RadioSignatures.matchBroadcast(result.device.address, record.deviceName, record.bytes)?.let { onHit(it.maker, it.id, result.rssi) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "Bluetooth scan failed: $errorCode")
        }
    }

    private val wifiReceiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION") // ScanResult.SSID is the only name available below API 33.
        override fun onReceive(context: Context, intent: Intent) {
            // The list also holds networks from earlier scans.
            val freshUs = SystemClock.elapsedRealtime() * 1_000 - FRESH_US
            wifi.scanResults.filter { it.timestamp >= freshUs }.forEach { check(it.BSSID ?: return@forEach, it.SSID, it.level) }
        }
    }

    private val wifiTick = object : Runnable {
        @Suppress("DEPRECATION") // No replacement exists; Android just limits how often it works.
        override fun run() {
            if (!scanAsRoot(full = ticks++ % SWEEPS == 0)) wifi.startScan()
            handler.postDelayed(this, if (rootScanner != null) ROOT_PERIOD_MS else WIFI_PERIOD_MS)
        }
    }

    /** Android quietly slows a long scan down, and Bluetooth may be switched on only during the ride. */
    private val bleTick = object : Runnable {
        override fun run() {
            stopBle()
            if (bluetooth?.isEnabled == true) {
                bluetooth.bluetoothLeScanner?.startScan(anyDevice(), farthest(bluetooth), bleCallback)
            }
            handler.postDelayed(this, BLE_PERIOD_MS)
        }
    }

    /** Reports every weak broadcast at once. The coded kind of Bluetooth reaches about four times as far as the usual one. */
    private fun farthest(adapter: BluetoothAdapter): ScanSettings = ScanSettings.Builder()
        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
        .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
        .apply { if (adapter.isLeExtendedAdvertisingSupported) setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED) }
        .build()

    private fun stopBle() {
        if (bluetooth?.isEnabled == true) bluetooth.bluetoothLeScanner?.stopScan(bleCallback)
    }

    fun start(asRoot: Boolean) {
        if (running) return
        running = true
        // Older versions have no such command, and nobody would notice that it fails.
        if (asRoot && Build.VERSION.SDK_INT >= 30) rootScanner = RootOps.openWifiScanner()?.also(::readSweeps)
        Log.i(TAG, "Bluetooth long range: ${bluetooth?.isEnabled == true && bluetooth.isLeCodedPhySupported}")
        ContextCompat.registerReceiver(
            context, wifiReceiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
        handler.post(wifiTick)
        handler.post(bleTick)
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(wifiTick)
        handler.removeCallbacks(bleTick)
        rootScanner?.destroy()
        rootScanner = null
        context.unregisterReceiver(wifiReceiver)
        stopBle()
    }

    /**
     * Android pauses unfiltered scans while the screen is off, so ask for the data types that
     * practically every device broadcasts: flags, services, names and manufacturer data. The zero mask accepts
     * any content; a filter with the type alone counts as unfiltered.
     */
    private fun anyDevice(): List<ScanFilter>? =
        if (Build.VERSION.SDK_INT < 33) null
        else listOf(0x01, 0x02, 0x03, 0x08, 0x09, 0x16, 0xFF).map { ScanFilter.Builder().setAdvertisingDataTypeWithData(it, byteArrayOf(0), byteArrayOf(0)).build() }

    private fun readSweeps(shell: Process) {
        thread(name = "wifi-sweeps") {
            val reader = SweepReader()
            try {
                shell.inputStream.bufferedReader().forEachLine { line -> reader.onLine(line)?.let { check(it.mac, it.name, it.rssi) } }
            } catch (e: IOException) {
                Log.i(TAG, "Wi-Fi sweeps ended: ${e.message}")
            }
        }
    }

    /** A [full] scan covers all channels and goes to the list of the system, a quick sweep comes to [readSweeps]. */
    private fun scanAsRoot(full: Boolean): Boolean {
        val shell = rootScanner ?: return false
        return try {
            shell.outputStream.write((if (full) "full\n" else "near\n").toByteArray())
            shell.outputStream.flush()
            true
        } catch (e: IOException) {
            Log.w(TAG, "Root Wi-Fi scanner ended: ${e.message}")
            rootScanner = null
            false
        }
    }

    private fun check(mac: String, name: String?, rssi: Int?) {
        RadioSignatures.match(mac, name)?.let { onHit(it, mac, rssi) }
    }

    private companion object {
        const val TAG = "RadarWatch"
        /** Root is not held back by the system. */
        const val ROOT_PERIOD_MS = 2_000L
        /** Every so many quick sweeps comes a full scan, which takes about four seconds and the hotspot suffers from it. */
        const val SWEEPS = 5
        const val WIFI_PERIOD_MS = 10_000L
        const val FRESH_US = 8_000_000L
        const val BLE_PERIOD_MS = 5 * 60_000L
    }
}
