package com.shounak.localmeshai.ai.hardware

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Android runtime permissions needed by the Bluetooth tools; shared by the tools and the Settings button. */
internal object BlePermissions {
    /** What to request from the Settings screen (all of them, in one dialog). */
    fun toRequest(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun forScan(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_SCAN else Manifest.permission.ACCESS_FINE_LOCATION

    /** API 30 connects with the install-time BLUETOOTH permission, so nothing is needed at runtime there. */
    fun forConnect(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Manifest.permission.BLUETOOTH_CONNECT else null

    fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun allGranted(context: Context): Boolean = toRequest().all { isGranted(context, it) }

    fun needs(permission: String): String =
        JSONObject().put("status", "needs_android_permission").put("permission", permission)
            .put("note", "Ask the user to open Settings > Agent & Tools > Connected hardware and tap \"Bluetooth permissions\", then try again.").toString()
}

/** Bluetooth LE scan and GATT read/write. Every call is bounded, connects fresh and always releases the connection. */
@SuppressLint("MissingPermission") // every entry point checks BlePermissions first
internal class BleDevices(context: Context) {
    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private fun unavailable(): String? = when {
        !appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) -> failure("this device has no Bluetooth LE")
        adapter == null -> failure("Bluetooth is not available")
        adapter?.isEnabled != true -> failure("Bluetooth is turned off; ask the user to turn it on")
        else -> null
    }

    private fun failure(message: String) = JSONObject().put("status", "error").put("message", message).toString()

    /** Bonded devices for list_connected_devices; permission-limited on API 31+. */
    fun bonded(): JSONObject {
        val result = JSONObject()
        forConnectMissing()?.let { return result.put("status", "needs_android_permission").put("permission", it) }
        val a = adapter ?: return result.put("status", "unavailable")
        val arr = JSONArray()
        runCatching {
            a.bondedDevices.orEmpty().take(50).forEach { arr.put(JSONObject().put("name", it.name ?: JSONObject.NULL).put("address", it.address)) }
        }
        return result.put("status", "ok").put("enabled", a.isEnabled).put("paired", arr)
    }

    private fun forConnectMissing(): String? = BlePermissions.forConnect()?.takeIf { !BlePermissions.isGranted(appContext, it) }

    fun scan(seconds: Int): String {
        val scanPermission = BlePermissions.forScan()
        if (!BlePermissions.isGranted(appContext, scanPermission)) return BlePermissions.needs(scanPermission)
        unavailable()?.let { return it }
        val scanner = adapter?.bluetoothLeScanner ?: return failure("Bluetooth LE scanner is not available")
        val found = LinkedHashMap<String, ScanResult>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                synchronized(found) { if (found.size < MAX_SCAN_RESULTS || found.containsKey(result.device.address)) found[result.device.address] = result }
            }
            override fun onScanFailed(errorCode: Int) { scanError = errorCode }
        }
        scanError = 0
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            try { Thread.sleep(seconds.coerceIn(1, MAX_SCAN_SECONDS) * 1000L) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
        if (scanError != 0) return failure("scan failed (error $scanError)")
        val devices = JSONArray()
        synchronized(found) {
            found.values.sortedByDescending { it.rssi }.forEach { r ->
                devices.put(JSONObject()
                    .put("name", r.scanRecord?.deviceName ?: JSONObject.NULL)
                    .put("address", r.device.address)
                    .put("rssi", r.rssi)
                    .put("service_uuids", JSONArray(r.scanRecord?.serviceUuids?.map { it.toString() }.orEmpty())))
            }
        }
        return JSONObject().put("status", "ok").put("count", devices.length()).put("devices", devices).toString()
    }

    @Volatile private var scanError = 0

    fun read(address: String?, service: String?, characteristic: String?): String =
        withCharacteristic(address, service, characteristic) { client, gatt, ch ->
            if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_READ) == 0) return@withCharacteristic failure("characteristic is not readable")
            client.beginOperation()
            if (!gatt.readCharacteristic(ch)) return@withCharacteristic failure("read could not be started")
            if (!client.awaitOperation()) return@withCharacteristic failure("read timed out")
            if (client.opStatus != BluetoothGatt.GATT_SUCCESS) return@withCharacteristic failure("read failed (GATT status ${client.opStatus})")
            val value = client.opValue ?: ByteArray(0)
            JSONObject().put("status", "ok").put("bytes", value.size).put("hex", HardwarePayload.toHex(value))
                .put("text", HardwarePayload.toDisplayText(value)).toString()
        }

    fun write(address: String?, service: String?, characteristic: String?, value: ByteArray, withResponse: Boolean): String =
        withCharacteristic(address, service, characteristic) { client, gatt, ch ->
            val canResponse = (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
            val canNoResponse = (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            if (!canResponse && !canNoResponse) return@withCharacteristic failure("characteristic is not writable")
            val useResponse = if (withResponse) canResponse else !canNoResponse
            val writeType = if (useResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            client.beginOperation()
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(ch, value, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run { ch.writeType = writeType; ch.value = value; gatt.writeCharacteristic(ch) }
            }
            if (!started) return@withCharacteristic failure("write could not be started")
            if (!client.awaitOperation()) return@withCharacteristic failure("write timed out")
            if (client.opStatus != BluetoothGatt.GATT_SUCCESS) return@withCharacteristic failure("write failed (GATT status ${client.opStatus})")
            JSONObject().put("status", "ok").put("bytes_written", value.size).put("with_response", useResponse).toString()
        }

    private fun withCharacteristic(
        address: String?, service: String?, characteristic: String?,
        block: (GattClient, BluetoothGatt, BluetoothGattCharacteristic) -> String
    ): String {
        val connectPermission = BlePermissions.forConnect()
        if (connectPermission != null && !BlePermissions.isGranted(appContext, connectPermission)) return BlePermissions.needs(connectPermission)
        unavailable()?.let { return it }
        val addr = address?.trim()?.uppercase().orEmpty()
        if (!BluetoothAdapter.checkBluetoothAddress(addr)) return failure("address must look like AA:BB:CC:DD:EE:FF")
        val serviceUuid = BleUuids.parse(service).getOrElse { return failure(it.message ?: "bad service UUID") }
        val charUuid = BleUuids.parse(characteristic).getOrElse { return failure(it.message ?: "bad characteristic UUID") }
        val device = adapter?.getRemoteDevice(addr) ?: return failure("Bluetooth is not available")
        val client = GattClient()
        val gatt = device.connectGatt(appContext, false, client, BluetoothDevice.TRANSPORT_LE) ?: return failure("could not start a connection")
        client.gatt = gatt
        try {
            if (!client.connected.await(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) return failure("connection timed out")
            if (!client.isConnected) return failure("could not connect (GATT status ${client.connectStatus})")
            if (!client.servicesDiscovered.await(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) return failure("service discovery timed out")
            if (client.servicesStatus != BluetoothGatt.GATT_SUCCESS) return failure("service discovery failed (GATT status ${client.servicesStatus})")
            val svc = gatt.getService(serviceUuid) ?: return failure("service $serviceUuid not found on the device")
            val ch = svc.getCharacteristic(charUuid) ?: return failure("characteristic $charUuid not found in that service")
            return block(client, gatt, ch)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return failure("cancelled")
        } finally {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    private class GattClient : BluetoothGattCallback() {
        @Volatile var gatt: BluetoothGatt? = null
        val connected = CountDownLatch(1)
        val servicesDiscovered = CountDownLatch(1)
        @Volatile var isConnected = false
        @Volatile var connectStatus = -1
        @Volatile var servicesStatus = -1
        @Volatile private var opLatch = CountDownLatch(1)
        @Volatile var opStatus = -1
        @Volatile var opValue: ByteArray? = null

        fun beginOperation() { opStatus = -1; opValue = null; opLatch = CountDownLatch(1) }
        fun awaitOperation(): Boolean = opLatch.await(OPERATION_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            connectStatus = status
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                isConnected = true
                connected.countDown()
                if (!gatt.discoverServices()) { servicesStatus = -1; servicesDiscovered.countDown() }
            } else {
                isConnected = false
                connected.countDown()
                servicesDiscovered.countDown()
                opLatch.countDown()
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            servicesStatus = status
            servicesDiscovered.countDown()
        }

        // API 33+ delivers the value through this overload; older releases use the deprecated one below.
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            opValue = value
            opStatus = status
            opLatch.countDown()
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            opValue = characteristic.value
            opStatus = status
            opLatch.countDown()
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            opStatus = status
            opLatch.countDown()
        }
    }

    companion object {
        const val MAX_SCAN_SECONDS = 10
        private const val MAX_SCAN_RESULTS = 50
        private const val CONNECT_TIMEOUT_SECONDS = 12L
        private const val OPERATION_TIMEOUT_SECONDS = 10L
    }
}
