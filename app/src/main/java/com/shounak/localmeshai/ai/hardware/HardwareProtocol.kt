package com.shounak.localmeshai.ai.hardware

import java.util.Locale
import java.util.UUID

/** Pure helpers for the hardware tools: no Android types, so they run in plain JVM tests. */

/** Names of the model-facing tools. [ASK] tools show a permission card; only [LIST_DEVICES] is SAFE. */
object HardwareToolNames {
    const val LIST_DEVICES = "list_connected_devices"
    const val USB_OPEN = "usb_serial_open"
    const val USB_WRITE = "usb_serial_write"
    const val USB_READ = "usb_serial_read"
    const val USB_CLOSE = "usb_serial_close"
    const val BROWSE_STORAGE = "browse_storage"
    const val READ_STORAGE_FILE = "read_storage_file"
    const val BLE_SCAN = "ble_scan"
    const val BLE_READ = "ble_read"
    const val BLE_WRITE = "ble_write"

    val ASK: Set<String> = setOf(
        USB_OPEN, USB_WRITE, USB_READ, USB_CLOSE, BROWSE_STORAGE, READ_STORAGE_FILE, BLE_SCAN, BLE_READ, BLE_WRITE
    )
    val ALL: Set<String> = ASK + LIST_DEVICES
}

/** CDC-ACM class requests (USB CDC PSTN subclass, section 6.3). */
object CdcLineCoding {
    const val REQUEST_TYPE_CLASS_INTERFACE_OUT = 0x21
    const val SET_LINE_CODING = 0x20
    const val SET_CONTROL_LINE_STATE = 0x22
    /** DTR (bit 0) and RTS (bit 1). */
    const val CONTROL_DTR_RTS = 0x03
    const val MIN_BAUD = 300
    const val MAX_BAUD = 4_000_000

    /** 7 byte LINE_CODING structure: dwDTERate (LE u32), bCharFormat, bParityType, bDataBits. */
    fun encode(baud: Int, stopBits: Int = 0, parity: Int = 0, dataBits: Int = 8): ByteArray {
        require(baud in MIN_BAUD..MAX_BAUD) { "baud must be $MIN_BAUD..$MAX_BAUD" }
        require(stopBits in 0..2) { "stopBits code must be 0 (1), 1 (1.5) or 2 (2)" }
        require(parity in 0..4) { "parity code must be 0..4" }
        require(dataBits in 5..8 || dataBits == 16) { "dataBits must be 5, 6, 7, 8 or 16" }
        return byteArrayOf(
            (baud and 0xFF).toByte(),
            ((baud shr 8) and 0xFF).toByte(),
            ((baud shr 16) and 0xFF).toByte(),
            ((baud shr 24) and 0xFF).toByte(),
            stopBits.toByte(), parity.toByte(), dataBits.toByte()
        )
    }
}

/** Parsing of model-supplied payloads (hex or UTF-8) with hard size limits. */
object HardwarePayload {
    const val USB_MAX_BYTES = 4096
    const val BLE_MAX_BYTES = 512

    fun parse(data: String?, encoding: String?, maxBytes: Int): Result<ByteArray> {
        if (data.isNullOrEmpty()) return Result.failure(IllegalArgumentException("data must not be empty"))
        val bytes = when (encoding?.trim()?.lowercase(Locale.ROOT)) {
            null, "", "utf8", "utf-8", "text" -> data.toByteArray(Charsets.UTF_8)
            "hex" -> parseHex(data).getOrElse { return Result.failure(it) }
            else -> return Result.failure(IllegalArgumentException("encoding must be \"hex\" or \"utf8\""))
        }
        if (bytes.isEmpty()) return Result.failure(IllegalArgumentException("data must not be empty"))
        if (bytes.size > maxBytes) return Result.failure(IllegalArgumentException("payload is ${bytes.size} bytes; the limit is $maxBytes"))
        return Result.success(bytes)
    }

    /** Accepts "0A1b", "0a 1b", "0x0a,0x1b", "0a:1b"; the digits must pair up into whole bytes. */
    fun parseHex(text: String): Result<ByteArray> {
        val digits = text.trim().split(Regex("[\\s,:\\-]+")).filter { it.isNotEmpty() }
            .joinToString("") { token -> if (token.startsWith("0x") || token.startsWith("0X")) token.substring(2) else token }
        if (digits.isEmpty()) return Result.failure(IllegalArgumentException("hex payload has no digits"))
        if (digits.length % 2 != 0) return Result.failure(IllegalArgumentException("hex payload needs an even number of digits"))
        val out = ByteArray(digits.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(digits[2 * i], 16)
            val lo = Character.digit(digits[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return Result.failure(IllegalArgumentException("hex payload contains a non-hex character"))
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return Result.success(out)
    }

    fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        bytes.forEach { append(String.format(Locale.ROOT, "%02x", it.toInt() and 0xFF)) }
    }

    /** UTF-8 text with control characters other than \n \r \t replaced, safe to hand to a model. */
    fun toDisplayText(bytes: ByteArray): String =
        String(bytes, Charsets.UTF_8).map { c -> if (c.isISOControl() && c != '\n' && c != '\r' && c != '\t') '\uFFFD' else c }.joinToString("")
}

/** Validates model-supplied relative paths inside a SAF tree. Names are matched against directory listings, never concatenated into Uris. */
object SafPath {
    const val MAX_SEGMENTS = 32
    const val MAX_SEGMENT_LENGTH = 255

    /** Empty list means the granted root. Rejects `.`/`..`, NUL, backslashes and control characters. */
    fun segments(path: String?): Result<List<String>> {
        val parts = (path ?: "").trim().split('/').filter { it.isNotEmpty() }
        if (parts.size > MAX_SEGMENTS) return Result.failure(IllegalArgumentException("path is too deep"))
        for (part in parts) {
            if (part == "." || part == "..") return Result.failure(IllegalArgumentException("\".\" and \"..\" are not allowed in paths"))
            if (part.length > MAX_SEGMENT_LENGTH) return Result.failure(IllegalArgumentException("a path segment is too long"))
            if (part.any { it == '\\' || it.isISOControl() }) return Result.failure(IllegalArgumentException("path contains an invalid character"))
        }
        return Result.success(parts)
    }
}

/** USB vendor/product helpers. */
object UsbIds {
    private val vendors = mapOf(
        0x2341 to "Arduino", 0x2A03 to "Arduino", 0x1B4F to "SparkFun", 0x239A to "Adafruit", 0x303A to "Espressif",
        0x2E8A to "Raspberry Pi", 0x0483 to "STMicroelectronics", 0x04D8 to "Microchip", 0x16C0 to "Van Ooijen / Teensy",
        0x0403 to "FTDI", 0x1A86 to "WCH (CH340/CH9102)", 0x10C4 to "Silicon Labs (CP210x)", 0x067B to "Prolific",
        0x18D1 to "Google", 0x04E8 to "Samsung", 0x046D to "Logitech", 0x0781 to "SanDisk", 0x058F to "Alcor", 0x0951 to "Kingston"
    )
    /** Serial bridge chips that speak vendor protocols instead of CDC-ACM. */
    private val unsupportedChipVendors = setOf(0x0403, 0x1A86, 0x10C4, 0x067B)

    fun vendorName(vendorId: Int): String? = vendors[vendorId]

    fun format(vendorId: Int, productId: Int): String =
        String.format(Locale.ROOT, "%04x:%04x", vendorId and 0xFFFF, productId and 0xFFFF)

    /** "2341:0043" (hex, optional 0x prefixes) to vendor/product ids, or null. */
    fun parse(spec: String?): Pair<Int, Int>? {
        val parts = spec?.trim()?.split(':') ?: return null
        if (parts.size != 2) return null
        fun hex(s: String): Int? = s.trim().removePrefix("0x").removePrefix("0X").takeIf { it.length in 1..4 }?.toIntOrNull(16)
        val v = hex(parts[0]) ?: return null
        val p = hex(parts[1]) ?: return null
        return v to p
    }

    /** Message for chips that need a vendor driver, or null when CDC-ACM might work. */
    fun unsupportedChipMessage(vendorId: Int): String? =
        if (vendorId in unsupportedChipVendors) {
            "${vendors[vendorId]} serial chips are not supported yet (they need a vendor-specific driver; only CDC-ACM devices such as Arduino, ESP32-S2/S3, Pico work)."
        } else null
}

/** Normalizes Bluetooth UUIDs; 16-bit and 32-bit short forms expand onto the Bluetooth base UUID. */
object BleUuids {
    private const val BASE_SUFFIX = "-0000-1000-8000-00805f9b34fb"

    fun parse(text: String?): Result<UUID> {
        val s = text?.trim()?.lowercase(Locale.ROOT).orEmpty().removePrefix("0x")
        val full = when {
            s.length == 4 && s.all { Character.digit(it, 16) >= 0 } -> "0000$s$BASE_SUFFIX"
            s.length == 8 && s.all { Character.digit(it, 16) >= 0 } -> "$s$BASE_SUFFIX"
            else -> s
        }
        return try {
            Result.success(UUID.fromString(full))
        } catch (_: IllegalArgumentException) {
            Result.failure(IllegalArgumentException("\"${text.orEmpty().take(40)}\" is not a valid Bluetooth UUID"))
        }
    }
}

/** Shared by the tools and the permission card wording: what the open USB serial session talks to. */
object HardwareSessionInfo {
    @Volatile var usbLabel: String? = null
}

/** Card wording for the hardware tools, kept free of Android types. */
object HardwareToolPolicy {
    fun title(toolName: String): String = when (toolName) {
        HardwareToolNames.LIST_DEVICES -> "connected device list"
        HardwareToolNames.USB_OPEN -> "USB serial open"
        HardwareToolNames.USB_WRITE -> "USB serial write"
        HardwareToolNames.USB_READ -> "USB serial read"
        HardwareToolNames.USB_CLOSE -> "USB serial close"
        HardwareToolNames.BROWSE_STORAGE -> "USB/folder browse"
        HardwareToolNames.READ_STORAGE_FILE -> "USB/folder file read"
        HardwareToolNames.BLE_SCAN -> "Bluetooth scan"
        HardwareToolNames.BLE_READ -> "Bluetooth read"
        HardwareToolNames.BLE_WRITE -> "Bluetooth write"
        else -> toolName
    }

    fun usbLabelFor(vendorId: Int, productId: Int): String {
        val id = UsbIds.format(vendorId, productId)
        val vendor = UsbIds.vendorName(vendorId)
        return if (vendor != null) "$id ($vendor)" else id
    }

    /** [argsJson] is the raw model arguments; parsing is lenient because the card must never throw. */
    fun detail(toolName: String, argsJson: String): String {
        val args = runCatching { org.json.JSONObject(argsJson) }.getOrDefault(org.json.JSONObject())
        val usb = HardwareSessionInfo.usbLabel?.let { "USB device $it" } ?: "the open USB serial device"
        fun size(): String {
            val data = args.optString("data")
            val bytes = if (args.optString("encoding").equals("hex", ignoreCase = true))
                HardwarePayload.parseHex(data).getOrNull()?.size else data.toByteArray(Charsets.UTF_8).size
            return if (bytes != null) "$bytes bytes" else "data"
        }
        fun ble() = "Bluetooth device ${args.optString("address").take(17)}, characteristic ${args.optString("characteristic").take(36)}"
        return when (toolName) {
            HardwareToolNames.LIST_DEVICES -> "Lists attached USB and paired Bluetooth devices."
            HardwareToolNames.USB_OPEN -> {
                val target = args.optString("device").ifBlank { "the attached USB device" }
                "Open USB device ${target.take(40)} as a serial port at ${args.optInt("baud", 115200)} baud. Android will ask you to allow USB access."
            }
            HardwareToolNames.USB_WRITE -> "Write ${size()} to $usb."
            HardwareToolNames.USB_READ -> "Read incoming data from $usb."
            HardwareToolNames.USB_CLOSE -> "Close the serial connection to $usb."
            HardwareToolNames.BROWSE_STORAGE -> "List files in \"${args.optString("path").ifBlank { "/" }.take(80)}\" on the USB drive or folder you granted access to."
            HardwareToolNames.READ_STORAGE_FILE -> "Read the text file \"${args.optString("path").take(80)}\" from the USB drive or folder you granted access to."
            HardwareToolNames.BLE_SCAN -> "Scan for nearby Bluetooth LE devices for ${args.optInt("seconds", 5).coerceIn(1, 10)} s."
            HardwareToolNames.BLE_READ -> "Connect to and read from ${ble()}."
            HardwareToolNames.BLE_WRITE -> "Write ${size()} to ${ble()}."
            else -> "Runs the tool \"$toolName\"."
        }
    }
}
