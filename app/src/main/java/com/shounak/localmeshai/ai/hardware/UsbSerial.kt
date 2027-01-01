package com.shounak.localmeshai.ai.hardware

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

/** A CDC-ACM serial connection driven directly through android.hardware.usb (no third-party driver). */
internal class UsbSerialPort private constructor(
    val device: UsbDevice,
    private val connection: UsbDeviceConnection,
    private val control: UsbInterface?,
    private val data: UsbInterface,
    private val inEndpoint: UsbEndpoint,
    private val outEndpoint: UsbEndpoint
) {
    val label: String = HardwareToolPolicy.usbLabelFor(device.vendorId, device.productId)
    private val lock = Any()
    private var closed = false

    /** Result of [read]. [bytes] is empty on timeout. */
    class ReadResult(val bytes: ByteArray)

    class Acm(val control: UsbInterface?, val data: UsbInterface, val inEndpoint: UsbEndpoint, val outEndpoint: UsbEndpoint)

    fun configure(baud: Int) {
        val ctrl = control ?: return // data-only gadgets have no line coding to set
        val coding = CdcLineCoding.encode(baud)
        connection.controlTransfer(
            CdcLineCoding.REQUEST_TYPE_CLASS_INTERFACE_OUT, CdcLineCoding.SET_LINE_CODING, 0, ctrl.id, coding, coding.size, CONTROL_TIMEOUT_MS
        )
        connection.controlTransfer(
            CdcLineCoding.REQUEST_TYPE_CLASS_INTERFACE_OUT, CdcLineCoding.SET_CONTROL_LINE_STATE, CdcLineCoding.CONTROL_DTR_RTS, ctrl.id, null, 0, CONTROL_TIMEOUT_MS
        )
    }

    /** Writes at most [HardwarePayload.USB_MAX_BYTES]; returns the number of bytes accepted. */
    fun write(bytes: ByteArray, timeoutMs: Int = 2000): Int = synchronized(lock) {
        check(!closed) { "port is closed" }
        require(bytes.size <= HardwarePayload.USB_MAX_BYTES) { "at most ${HardwarePayload.USB_MAX_BYTES} bytes per call" }
        var offset = 0
        while (offset < bytes.size) {
            val n = connection.bulkTransfer(outEndpoint, bytes, offset, bytes.size - offset, timeoutMs.coerceIn(1, MAX_TIMEOUT_MS))
            if (n <= 0) break
            offset += n
        }
        offset
    }

    /** Waits up to [timeoutMs] for a first chunk, then drains what is already buffered, up to [maxBytes]. */
    fun read(timeoutMs: Int, maxBytes: Int): ReadResult = synchronized(lock) {
        check(!closed) { "port is closed" }
        val limit = maxBytes.coerceIn(1, HardwarePayload.USB_MAX_BYTES)
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(limit)
        var wait = timeoutMs.coerceIn(1, MAX_TIMEOUT_MS)
        while (out.size() < limit) {
            val n = connection.bulkTransfer(inEndpoint, buffer, minOf(buffer.size, limit - out.size()), wait)
            if (n <= 0) break
            out.write(buffer, 0, n)
            wait = DRAIN_TIMEOUT_MS
        }
        ReadResult(out.toByteArray())
    }

    fun close() = synchronized(lock) {
        if (closed) return@synchronized
        closed = true
        runCatching { connection.releaseInterface(data) }
        control?.let { runCatching { connection.releaseInterface(it) } }
        runCatching { connection.close() }
        Unit
    }

    companion object {
        const val MAX_TIMEOUT_MS = 5000
        private const val CONTROL_TIMEOUT_MS = 1000
        private const val DRAIN_TIMEOUT_MS = 50

        /** CDC data interface (class 0x0A) with bulk IN and OUT, plus the ACM control interface (class 0x02 subclass 0x02) if present. */
        fun findAcm(device: UsbDevice): Acm? {
            var control: UsbInterface? = null
            var data: UsbInterface? = null
            for (i in 0 until device.interfaceCount) {
                val itf = device.getInterface(i)
                if (itf.interfaceClass == UsbConstants.USB_CLASS_COMM && itf.interfaceSubclass == 2 && control == null) control = itf
                if (itf.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA && data == null) data = itf
            }
            val dataItf = data ?: return null
            var bulkIn: UsbEndpoint? = null
            var bulkOut: UsbEndpoint? = null
            for (e in 0 until dataItf.endpointCount) {
                val ep = dataItf.getEndpoint(e)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) { if (bulkIn == null) bulkIn = ep }
                else if (bulkOut == null) bulkOut = ep
            }
            return if (bulkIn != null && bulkOut != null) Acm(control, dataItf, bulkIn, bulkOut) else null
        }

        /**
         * Opens [device] (the caller already holds USB permission). Throws [IllegalStateException] with a user-facing
         * message when the device is not CDC-ACM, including the named unsupported chip families.
         */
        fun open(manager: UsbManager, device: UsbDevice, baud: Int): UsbSerialPort {
            CdcLineCoding.encode(baud) // validates the baud rate before touching the device
            val acm = findAcm(device)
                ?: throw IllegalStateException(
                    UsbIds.unsupportedChipMessage(device.vendorId)
                        ?: "This USB device does not expose a CDC-ACM serial interface; it is not supported yet."
                )
            val connection = manager.openDevice(device) ?: throw IllegalStateException("Android refused to open the USB device (permission missing?)")
            try {
                acm.control?.let { check(connection.claimInterface(it, true)) { "could not claim the USB control interface" } }
                check(connection.claimInterface(acm.data, true)) { "could not claim the USB data interface" }
                val port = UsbSerialPort(device, connection, acm.control, acm.data, acm.inEndpoint, acm.outEndpoint)
                port.configure(baud)
                return port
            } catch (e: Exception) {
                runCatching { connection.close() }
                throw e
            }
        }
    }
}

/** At most one open serial port at a time; the model-facing tools share it. */
internal object UsbSerialSession {
    private var port: UsbSerialPort? = null

    @Synchronized fun current(): UsbSerialPort? = port

    @Synchronized fun replace(next: UsbSerialPort) {
        port?.close()
        port = next
        HardwareSessionInfo.usbLabel = next.label
    }

    @Synchronized fun close(): Boolean {
        val had = port != null
        port?.close()
        port = null
        HardwareSessionInfo.usbLabel = null
        return had
    }
}
