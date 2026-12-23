package com.ambry.radarwatch.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import com.ambry.radarwatch.core.LinkCode
import java.util.UUID

private const val TAG = "RadarWatch"
private val BEACON = ParcelUuid(UUID.fromString("5b1c7f0e-3d0a-4b57-9a53-6f2d8c1e94ab"))

/**
 * Tells the controlling phone that the dash phone is near, so that it can turn its hotspot on. Nothing gets connected or
 * paired, the car radio keeps the Bluetooth of the controlling phone for itself. Strangers see only bytes that change
 * every hour.
 */
@SuppressLint("MissingPermission") // A missing permission ends in SecurityException, which is handled.
class DashBeacon(context: Context, private val code: LinkCode) {
    private val bluetooth = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var hour = -1L
    private val callback = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            Log.w(TAG, "The beacon failed: $errorCode")
            hour = -1
        }
    }

    /** Call it again now and then, because the bytes follow the clock. */
    fun keepOn() {
        val now = LinkCode.hourOf(System.currentTimeMillis())
        val advertiser = bluetooth?.takeIf { it.isEnabled }?.bluetoothLeAdvertiser
        if (advertiser == null) {
            hour = -1
            return
        }
        if (hour == now) return
        try {
            advertiser.stopAdvertising(callback)
            val settings = AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).setConnectable(false).build()
            advertiser.startAdvertising(settings, AdvertiseData.Builder().addServiceData(BEACON, code.beacon(now)).build(), callback)
            hour = now
        } catch (e: SecurityException) {
            Log.w(TAG, "The beacon needs the Bluetooth permission", e)
        }
    }

    /** Bluetooth was switched, which ends the broadcast without a word. */
    fun forget() {
        hour = -1
    }

    fun off() {
        if (hour < 0) return
        hour = -1
        try {
            bluetooth?.takeIf { it.isEnabled }?.bluetoothLeAdvertiser?.stopAdvertising(callback)
        } catch (e: SecurityException) {
            Log.w(TAG, "The beacon needs the Bluetooth permission", e)
        }
    }
}

/** Notices [DashBeacon] of the linked phone. The Bluetooth chip looks for it by itself, also with the screen off. */
@SuppressLint("MissingPermission") // A missing permission ends in SecurityException, which is handled.
class BeaconWatcher(context: Context, private val code: LinkCode, private val onSeen: () -> Unit) {
    private val bluetooth = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var running = false
    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val data = result.scanRecord?.getServiceData(BEACON) ?: return
            val hour = LinkCode.hourOf(System.currentTimeMillis())
            if ((hour - 1..hour + 1).any { code.beacon(it).contentEquals(data) }) onSeen()
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "Looking for the beacon failed: $errorCode")
            running = false
        }
    }

    /** Does nothing when it already runs. */
    fun keepOn() {
        val scanner = bluetooth?.takeIf { it.isEnabled }?.bluetoothLeScanner
        if (scanner == null) {
            running = false
            return
        }
        if (running) return
        try {
            val filter = ScanFilter.Builder().setServiceData(BEACON, byteArrayOf(0), byteArrayOf(0)).build()
            scanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build(), callback)
            running = true
        } catch (e: SecurityException) {
            Log.w(TAG, "Looking for the dash phone needs the Bluetooth permission", e)
        }
    }

    /** Bluetooth was switched, which ends the search without a word. */
    fun forget() {
        running = false
    }

    fun off() {
        if (!running) return
        running = false
        try {
            bluetooth?.takeIf { it.isEnabled }?.bluetoothLeScanner?.stopScan(callback)
        } catch (e: SecurityException) {
            Log.w(TAG, "Looking for the dash phone needs the Bluetooth permission", e)
        }
    }
}
