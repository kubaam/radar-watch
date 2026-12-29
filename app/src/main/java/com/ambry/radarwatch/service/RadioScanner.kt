package com.ambry.radarwatch.service

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.ambry.radarwatch.core.NearbyRadios
import com.ambry.radarwatch.core.RadioSignatures
import com.ambry.radarwatch.core.SweepPlan
import com.ambry.radarwatch.core.SweepReader
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Listens for Wi-Fi and Bluetooth LE transmitters of enforcement equipment while driving. */
@SuppressLint("MissingPermission") // The service runs only with the location permission, the one for Bluetooth is in canHearBluetooth().
class RadioScanner(private val context: Context, private val onHit: (maker: String, mac: String, rssi: Int?) -> Unit) {
    private val wifi = context.getSystemService(WifiManager::class.java)
    private val bluetooth = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var rootScanner: Process? = null
    private var ticks = 0
    private var broadcasts = 0
    private val networks = AtomicInteger()
    private val nearby = NearbyRadios()

    private val bleCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val record = result.scanRecord ?: return
            broadcasts++
            nearby.onHeard(result.device.address, record.deviceName, record.bytes, result.rssi, SystemClock.elapsedRealtime())
            RadioSignatures.matchBroadcast(result.device.address, record.deviceName, record.bytes)?.let { onHit(it.maker, it.id, result.rssi) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "Bluetooth scan failed: $errorCode")
            DebugLog.add("Bluetooth scan failed: $errorCode")
            if (running) scanBluetooth(BLE_RETRY_MS)
        }
    }

    private val bluetoothSwitched = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON) scanBluetooth()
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
            val tick = ticks++
            val what = when {
                context.wifiNetworks().isNotEmpty() -> SweepPlan.connected(tick).joinToString(" ")
                tick % SWEEPS == 0 -> "full"
                else -> "near"
            }
            // Calling out gets answers from more networks nearby, listening catches those too far away to hear this phone.
            if (!scanAsRoot(if (what != "full" && tick % 2 == 1) "$what passive" else what)) wifi.startScan()
            handler.postDelayed(this, if (rootScanner != null) ROOT_PERIOD_MS else WIFI_PERIOD_MS)
        }
    }

    /** Android quietly slows a long scan down, so it has to be started again from time to time. */
    private val bleTick = object : Runnable {
        override fun run() {
            stopBle()
            if (bluetooth != null && context.canHearBluetooth()) {
                bluetooth.bluetoothLeScanner?.startScan(anyDevice(), farthest(bluetooth), bleCallback)
            }
            handler.postDelayed(this, BLE_PERIOD_MS)
        }
    }

    /** Says every minute whether the radios hear anything at all. A deaf Bluetooth scan is started again. */
    private val healthTick = object : Runnable {
        override fun run() {
            val bluetoothOn = context.canHearBluetooth()
            DebugLog.add("Radio: Bluetooth ${if (bluetoothOn) "on" else "OFF"}, $broadcasts broadcasts, ${networks.getAndSet(0)} networks seen in a minute, root scan ${rootScanner != null}, on Wi-Fi ${context.wifiNetworks().isNotEmpty()}")
            if (bluetoothOn && broadcasts == 0) scanBluetooth()
            broadcasts = 0
            handler.postDelayed(this, HEALTH_MS)
        }
    }

    /** Writes everything unknown around the car to the debug log. */
    fun logNearby() {
        DebugLog.add("Patrol marked by the driver, transmitters of the last 2 minutes:")
        nearby.describe(SystemClock.elapsedRealtime()).forEach { DebugLog.add("  $it") }
    }

    private fun scanBluetooth(delayMs: Long = 0) {
        handler.removeCallbacks(bleTick)
        handler.postDelayed(bleTick, delayMs)
    }

    /**
     * Reports every weak broadcast at once. All known equipment sends the usual kind of Bluetooth, so the radio
     * must not share its time with the coded one for long distances.
     */
    private fun farthest(adapter: BluetoothAdapter): ScanSettings = ScanSettings.Builder()
        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
        .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
        .apply { if (adapter.isLeExtendedAdvertisingSupported) setLegacy(false).setPhy(BluetoothDevice.PHY_LE_1M) }
        .build()

    private fun stopBle() {
        if (context.canHearBluetooth()) bluetooth?.bluetoothLeScanner?.stopScan(bleCallback)
    }

    fun start(asRoot: Boolean) {
        if (running) return
        running = true
        // Older versions have no such command, and nobody would notice that it fails.
        if (asRoot && Build.VERSION.SDK_INT >= 30) rootScanner = RootOps.openWifiScanner()?.also(::readSweeps)
        ContextCompat.registerReceiver(
            context, wifiReceiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
        ContextCompat.registerReceiver(context, bluetoothSwitched, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        handler.post(wifiTick)
        scanBluetooth()
        broadcasts = 0
        handler.postDelayed(healthTick, HEALTH_MS)
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(wifiTick)
        handler.removeCallbacks(bleTick)
        handler.removeCallbacks(healthTick)
        rootScanner?.destroy()
        rootScanner = null
        context.unregisterReceiver(wifiReceiver)
        context.unregisterReceiver(bluetoothSwitched)
        stopBle()
    }

    /**
     * Android pauses unfiltered scans while the screen is off, so ask for the data types that
     * practically every device broadcasts: flags, services, names and manufacturer data. The zero mask accepts
     * any content; a filter with the type alone counts as unfiltered. Before Android 13 any filter in the list is
     * enough. After it the empty one lets everything through on chips that cannot filter by type.
     */
    private fun anyDevice(): List<ScanFilter> {
        val everything = ScanFilter.Builder().build()
        if (Build.VERSION.SDK_INT < 33) return listOf(everything)
        return listOf(0x01, 0x02, 0x03, 0x08, 0x09, 0x16, 0xFF)
            .map { ScanFilter.Builder().setAdvertisingDataTypeWithData(it, byteArrayOf(0), byteArrayOf(0)).build() } + everything
    }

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

    /** [what] is explained at [RootOps.openWifiScanner]. A full scan goes to the list of the system, a quick sweep comes to [readSweeps]. */
    private fun scanAsRoot(what: String): Boolean {
        val shell = rootScanner ?: return false
        return try {
            shell.outputStream.write("$what\n".toByteArray())
            shell.outputStream.flush()
            true
        } catch (e: IOException) {
            Log.w(TAG, "Root Wi-Fi scanner ended: ${e.message}")
            rootScanner = null
            false
        }
    }

    private fun check(mac: String, name: String?, rssi: Int?) {
        networks.incrementAndGet()
        nearby.onHeard(mac, name, null, rssi ?: UNKNOWN_DBM, SystemClock.elapsedRealtime())
        RadioSignatures.match(mac, name)?.let { onHit(it, mac, rssi) }
    }

    private companion object {
        const val TAG = "RadarWatch"
        /** Root is not held back by the system. */
        const val ROOT_PERIOD_MS = 2_000L
        /** Off any network every so many sweeps comes a full scan, which takes about four seconds and also finds the hotspot. */
        const val SWEEPS = 5
        const val WIFI_PERIOD_MS = 10_000L
        const val FRESH_US = 8_000_000L
        const val BLE_PERIOD_MS = 5 * 60_000L
        /** Android allows five starts in half a minute. */
        const val BLE_RETRY_MS = 30_000L
        const val HEALTH_MS = 60_000L
        const val UNKNOWN_DBM = -100
    }
}

/** Also a hotspot without internet, which Android does not make the active network. */
@Suppress("DEPRECATION") // The replacement reports changes, while the question here is what there is now.
fun Context.wifiNetworks(): List<Network> = getSystemService(ConnectivityManager::class.java).run {
    allNetworks.filter { getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
}

fun Context.mayScanBluetooth(): Boolean =
    Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED

fun Context.canHearBluetooth(): Boolean =
    mayScanBluetooth() && getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
