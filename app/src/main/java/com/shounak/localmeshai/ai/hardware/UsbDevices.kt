package com.shounak.localmeshai.ai.hardware

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/** Lists attached USB devices and asks Android for per-device access. Nothing is opened here. */
internal class UsbDevices(context: Context) {
    private val appContext = context.applicationContext
    val manager: UsbManager? = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager

    fun attached(): List<UsbDevice> = manager?.deviceList?.values?.sortedBy { it.deviceName }.orEmpty()

    /** Matches "vid:pid" (hex) or the exact system device name such as /dev/bus/usb/001/004. */
    fun find(spec: String?): UsbDevice? {
        val devices = attached()
        val trimmed = spec?.trim().orEmpty()
        if (trimmed.isEmpty()) return devices.singleOrNull()
        devices.firstOrNull { it.deviceName == trimmed }?.let { return it }
        val ids = UsbIds.parse(trimmed) ?: return null
        return devices.firstOrNull { it.vendorId == ids.first && it.productId == ids.second }
    }

    fun hasPermission(device: UsbDevice): Boolean = manager?.hasPermission(device) == true

    /** Shows Android's USB permission dialog. Returns false on denial or after [timeoutMillis]. */
    suspend fun requestPermission(device: UsbDevice, timeoutMillis: Long = 30_000L): Boolean {
        val usb = manager ?: return false
        if (usb.hasPermission(device)) return true
        val result = withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (intent.action != ACTION_USB_PERMISSION) return
                        runCatching { appContext.unregisterReceiver(this) }
                        if (cont.isActive) cont.resume(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                    }
                }
                ContextCompat.registerReceiver(
                    appContext, receiver, IntentFilter(ACTION_USB_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED
                )
                cont.invokeOnCancellation { runCatching { appContext.unregisterReceiver(receiver) } }
                // The system fills in the result extras, so the PendingIntent must be mutable; the package makes it explicit.
                val pending = PendingIntent.getBroadcast(
                    appContext, 0, Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName), PendingIntent.FLAG_MUTABLE
                )
                try {
                    usb.requestPermission(device, pending)
                } catch (e: SecurityException) {
                    runCatching { appContext.unregisterReceiver(receiver) }
                    if (cont.isActive) cont.resume(false)
                }
            }
        }
        return result == true && usb.hasPermission(device)
    }

    fun describe(device: UsbDevice): JSONObject {
        val interfaces = JSONArray()
        for (i in 0 until device.interfaceCount) {
            val itf = device.getInterface(i)
            interfaces.put(JSONObject().put("id", itf.id).put("class", itf.interfaceClass)
                .put("subclass", itf.interfaceSubclass).put("endpoints", itf.endpointCount))
        }
        val hasAcm = UsbSerialPort.findAcm(device) != null
        // manufacturerName/productName/serialNumber need the device permission on API 29+; skip them until it is granted.
        val granted = hasPermission(device)
        return JSONObject()
            .put("id", UsbIds.format(device.vendorId, device.productId))
            .put("device_name", device.deviceName)
            .put("vendor", UsbIds.vendorName(device.vendorId) ?: JSONObject.NULL)
            .put("manufacturer", if (granted) device.manufacturerName ?: JSONObject.NULL else JSONObject.NULL)
            .put("product", if (granted) device.productName ?: JSONObject.NULL else JSONObject.NULL)
            .put("device_class", device.deviceClass)
            .put("has_permission", granted)
            .put("serial_capable", hasAcm)
            .put("serial_note", if (hasAcm) JSONObject.NULL else UsbIds.unsupportedChipMessage(device.vendorId) ?: JSONObject.NULL)
            .put("interfaces", interfaces)
    }

    fun listJson(): JSONArray = JSONArray().also { arr -> attached().forEach { arr.put(describe(it)) } }

    companion object {
        const val ACTION_USB_PERMISSION = "com.shounak.localmeshai.USB_PERMISSION"
    }
}
