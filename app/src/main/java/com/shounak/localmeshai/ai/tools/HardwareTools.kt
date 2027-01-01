package com.shounak.localmeshai.ai.tools

import android.content.Context
import com.shounak.localmeshai.ai.hardware.BleDevices
import com.shounak.localmeshai.ai.hardware.HardwarePayload
import com.shounak.localmeshai.ai.hardware.HardwareToolNames
import com.shounak.localmeshai.ai.hardware.StorageGrant
import com.shounak.localmeshai.ai.hardware.UsbDevices
import com.shounak.localmeshai.ai.hardware.UsbSerialPort
import com.shounak.localmeshai.ai.hardware.UsbSerialSession
import com.shounak.localmeshai.ai.hardware.UsbStorage
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Model-facing hardware tools. Registered by [LocalTools] only when the "Connected hardware" setting is on and the
 * conversation runs through [ToolCallingLoop] (permission cards). All but [HardwareToolNames.LIST_DEVICES] are
 * [ToolRisk.ASK] in [ToolPermissionPolicy].
 */
internal object HardwareTools {
    /** Covers the USB permission dialog (30 s) plus opening; BLE steps are individually bounded below this. */
    const val TIMEOUT_MILLIS = 45_000L

    fun create(context: Context): List<ChatTool> {
        val usb = UsbDevices(context)
        val ble = BleDevices(context)
        val storage = UsbStorage(context)
        val grant = StorageGrant(context)
        return listOf(
            ListDevicesTool(usb, ble, grant),
            UsbSerialOpenTool(usb),
            UsbSerialWriteTool(),
            UsbSerialReadTool(),
            UsbSerialCloseTool(),
            BrowseStorageTool(storage),
            ReadStorageFileTool(storage),
            BleScanTool(ble),
            BleReadTool(ble),
            BleWriteTool(ble)
        )
    }

    internal fun error(message: String): String = JSONObject().put("status", "error").put("message", message).toString()
}

internal abstract class HardwareTool(
    final override val name: String,
    private val description: String,
    private val propertiesJson: String,
    private val required: List<String> = emptyList()
) : ChatTool {
    override fun getToolDescriptionJsonString(): String = JSONObject().put("name", name).put("description", description)
        .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject(propertiesJson))
            .put("required", JSONArray(required)).put("additionalProperties", false)).toString()

    override fun execute(paramsJsonString: String): String = try {
        run(JSONObject(paramsJsonString))
    } catch (_: JSONException) { HardwareTools.error("Invalid JSON arguments") }
    catch (e: SecurityException) { HardwareTools.error("Android denied access: ${e.message?.take(120) ?: "permission missing"}") }
    catch (e: IllegalStateException) { HardwareTools.error(e.message?.take(240) ?: "operation failed") }
    catch (e: IllegalArgumentException) { HardwareTools.error(e.message?.take(240) ?: "invalid argument") }
    catch (e: Exception) { HardwareTools.error("Hardware operation failed: ${e.javaClass.simpleName}") }

    protected abstract fun run(args: JSONObject): String

    protected fun optString(args: JSONObject, key: String): String? = if (args.has(key) && !args.isNull(key)) args.get(key).toString() else null
}

private const val ENCODING_PROP = "\"encoding\":{\"type\":\"string\",\"enum\":[\"utf8\",\"hex\"],\"description\":\"Payload encoding: plain UTF-8 text (default) or hex bytes such as 0a1b\"}"

internal class ListDevicesTool(private val usb: UsbDevices, private val ble: BleDevices, private val grant: StorageGrant) :
    HardwareTool(HardwareToolNames.LIST_DEVICES, "List USB devices attached to the phone, paired Bluetooth devices and whether a USB drive/folder was granted. Read-only.", "{}") {
    override fun run(args: JSONObject): String = JSONObject().put("status", "ok")
        .put("usb", usb.listJson())
        .put("bluetooth", ble.bonded())
        .put("storage", JSONObject().put("granted", grant.treeUri() != null).put("name", grant.displayName() ?: JSONObject.NULL))
        .toString()
}

internal class UsbSerialOpenTool(private val usb: UsbDevices) : HardwareTool(
    HardwareToolNames.USB_OPEN,
    "Open an attached USB CDC-ACM serial device (Arduino, ESP32-S2/S3, Pico...). FTDI/CH340/CP210x chips are not supported yet. Only one port is open at a time.",
    """{"device":{"type":"string","description":"USB id like \"2341:0043\" or the device_name from list_connected_devices; optional when exactly one device is attached"},"baud":{"type":"integer","description":"Baud rate, default 115200"}}"""
) {
    override fun run(args: JSONObject): String {
        val manager = usb.manager ?: return HardwareTools.error("USB host is not available on this device")
        val device = usb.find(optString(args, "device")) ?: return HardwareTools.error(
            "No matching USB device is attached. Call list_connected_devices to see the attached ones."
        )
        val baud = args.optInt("baud", 115_200)
        if (!usb.hasPermission(device) && !runBlocking { usb.requestPermission(device) }) {
            return JSONObject().put("status", "usb_permission_denied")
                .put("note", "The user did not grant USB access to this device.").toString()
        }
        val port = UsbSerialPort.open(manager, device, baud)
        UsbSerialSession.replace(port)
        return JSONObject().put("status", "ok").put("device", port.label).put("baud", baud).toString()
    }
}

internal class UsbSerialWriteTool : HardwareTool(
    HardwareToolNames.USB_WRITE, "Write bytes to the open USB serial port (max ${HardwarePayload.USB_MAX_BYTES} bytes per call).",
    """{"data":{"type":"string","description":"The payload"},$ENCODING_PROP}""", listOf("data")
) {
    override fun run(args: JSONObject): String {
        val port = UsbSerialSession.current() ?: return HardwareTools.error("No USB serial port is open; call usb_serial_open first")
        val bytes = HardwarePayload.parse(optString(args, "data"), optString(args, "encoding"), HardwarePayload.USB_MAX_BYTES)
            .getOrElse { return HardwareTools.error(it.message ?: "invalid payload") }
        val written = port.write(bytes)
        return JSONObject().put("status", if (written == bytes.size) "ok" else "partial").put("bytes_written", written).toString()
    }
}

internal class UsbSerialReadTool : HardwareTool(
    HardwareToolNames.USB_READ, "Read data from the open USB serial port, waiting up to timeout_ms (max ${UsbSerialPort.MAX_TIMEOUT_MS}).",
    """{"timeout_ms":{"type":"integer","description":"How long to wait for data, default 1000, max ${UsbSerialPort.MAX_TIMEOUT_MS}"},"max_bytes":{"type":"integer","description":"Default 1024, max ${HardwarePayload.USB_MAX_BYTES}"}}"""
) {
    override fun run(args: JSONObject): String {
        val port = UsbSerialSession.current() ?: return HardwareTools.error("No USB serial port is open; call usb_serial_open first")
        val result = port.read(args.optInt("timeout_ms", 1000), args.optInt("max_bytes", 1024))
        return JSONObject().put("status", "ok").put("bytes", result.bytes.size)
            .put("hex", HardwarePayload.toHex(result.bytes)).put("text", HardwarePayload.toDisplayText(result.bytes)).toString()
    }
}

internal class UsbSerialCloseTool : HardwareTool(HardwareToolNames.USB_CLOSE, "Close the open USB serial port.", "{}") {
    override fun run(args: JSONObject): String = JSONObject().put("status", "ok").put("was_open", UsbSerialSession.close()).toString()
}

internal class BrowseStorageTool(private val storage: UsbStorage) : HardwareTool(
    HardwareToolNames.BROWSE_STORAGE,
    "List files and folders inside the USB drive or folder the user granted access to (read-only, ${UsbStorage.MAX_ENTRIES} entries per page).",
    """{"path":{"type":"string","description":"Folder path relative to the granted root, e.g. \"docs/2024\"; omit for the root"},"offset":{"type":"integer","description":"Skip this many entries (use next_offset from the previous page)"}}"""
) {
    override fun run(args: JSONObject): String = storage.browse(optString(args, "path"), args.optInt("offset", 0))
}

internal class ReadStorageFileTool(private val storage: UsbStorage) : HardwareTool(
    HardwareToolNames.READ_STORAGE_FILE,
    "Read a text file (up to ${UsbStorage.MAX_READ_BYTES / 1024} KB) from the granted USB drive or folder.",
    """{"path":{"type":"string","description":"File path relative to the granted root"}}""", listOf("path")
) {
    override fun run(args: JSONObject): String = storage.readText(optString(args, "path"))
}

internal class BleScanTool(private val ble: BleDevices) : HardwareTool(
    HardwareToolNames.BLE_SCAN, "Scan for nearby Bluetooth LE devices (up to ${BleDevices.MAX_SCAN_SECONDS} seconds).",
    """{"seconds":{"type":"integer","description":"Scan duration, default 5, max ${BleDevices.MAX_SCAN_SECONDS}"}}"""
) {
    override fun run(args: JSONObject): String = ble.scan(args.optInt("seconds", 5))
}

internal class BleReadTool(private val ble: BleDevices) : HardwareTool(
    HardwareToolNames.BLE_READ, "Connect to a Bluetooth LE device and read one GATT characteristic.",
    """{"address":{"type":"string","description":"Device address from ble_scan, AA:BB:CC:DD:EE:FF"},"service":{"type":"string","description":"Service UUID (full or 16-bit like 180F)"},"characteristic":{"type":"string","description":"Characteristic UUID (full or 16-bit like 2A19)"}}""",
    listOf("address", "service", "characteristic")
) {
    override fun run(args: JSONObject): String = ble.read(optString(args, "address"), optString(args, "service"), optString(args, "characteristic"))
}

internal class BleWriteTool(private val ble: BleDevices) : HardwareTool(
    HardwareToolNames.BLE_WRITE, "Connect to a Bluetooth LE device and write bytes (max ${HardwarePayload.BLE_MAX_BYTES}) to one GATT characteristic.",
    """{"address":{"type":"string","description":"Device address from ble_scan"},"service":{"type":"string","description":"Service UUID"},"characteristic":{"type":"string","description":"Characteristic UUID"},"data":{"type":"string","description":"The payload"},$ENCODING_PROP,"with_response":{"type":"boolean","description":"Wait for the device to acknowledge the write (default true)"}}""",
    listOf("address", "service", "characteristic", "data")
) {
    override fun run(args: JSONObject): String {
        val bytes = HardwarePayload.parse(optString(args, "data"), optString(args, "encoding"), HardwarePayload.BLE_MAX_BYTES)
            .getOrElse { return HardwareTools.error(it.message ?: "invalid payload") }
        return ble.write(
            optString(args, "address"), optString(args, "service"), optString(args, "characteristic"),
            bytes, args.optBoolean("with_response", true)
        )
    }
}
