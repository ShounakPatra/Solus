package com.shounak.localmeshai.ai.hardware

import com.shounak.localmeshai.ai.tools.ToolPermissionPolicy
import com.shounak.localmeshai.ai.tools.ToolRisk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareProtocolTest {
    @After fun reset() { HardwareSessionInfo.usbLabel = null }

    @Test fun lineCodingIsLittleEndianWith8N1() = runBlocking<Unit> {
        // 115200 = 0x0001C200
        assertArrayEquals(byteArrayOf(0x00, 0xC2.toByte(), 0x01, 0x00, 0x00, 0x00, 0x08), CdcLineCoding.encode(115_200))
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x25, 0x00, 0x00, 0x00, 0x00, 0x08), CdcLineCoding.encode(9_600))
        assertEquals(7, CdcLineCoding.encode(1_000_000).size)
    }

    @Test fun lineCodingRejectsBadValues() = runBlocking<Unit> {
        listOf(0, 299, 4_000_001, -5).forEach { baud ->
            assertTrue(runCatching { CdcLineCoding.encode(baud) }.isFailure)
        }
        assertTrue(runCatching { CdcLineCoding.encode(9600, dataBits = 9) }.isFailure)
        assertEquals(0x20, CdcLineCoding.SET_LINE_CODING)
        assertEquals(0x22, CdcLineCoding.SET_CONTROL_LINE_STATE)
    }

    @Test fun parsesUtf8AndHexPayloads() = runBlocking<Unit> {
        assertArrayEquals("héllo\n".toByteArray(), HardwarePayload.parse("héllo\n", null, 64).getOrThrow())
        assertArrayEquals(byteArrayOf(0x0a, 0x1b, 0xff.toByte()), HardwarePayload.parse("0a 1B FF", "hex", 64).getOrThrow())
        assertArrayEquals(byteArrayOf(0x01, 0x02), HardwarePayload.parse("0x01, 0x02", "HEX", 64).getOrThrow())
        assertArrayEquals(byteArrayOf(0x0a, 0x1b), HardwarePayload.parse("0a:1b", "hex", 64).getOrThrow())
        assertEquals("0a1bff", HardwarePayload.toHex(byteArrayOf(0x0a, 0x1b, 0xff.toByte())))
    }

    @Test fun rejectsBadPayloads() = runBlocking<Unit> {
        assertTrue(HardwarePayload.parse("", "hex", 64).isFailure)
        assertTrue(HardwarePayload.parse(null, null, 64).isFailure)
        assertTrue(HardwarePayload.parse("abc", "hex", 64).isFailure)      // odd digits
        assertTrue(HardwarePayload.parse("zz", "hex", 64).isFailure)       // not hex
        assertTrue(HardwarePayload.parse("hi", "base64", 64).isFailure)    // unknown encoding
    }

    @Test fun enforcesPayloadLimits() = runBlocking<Unit> {
        assertTrue(HardwarePayload.parse("a".repeat(HardwarePayload.BLE_MAX_BYTES), null, HardwarePayload.BLE_MAX_BYTES).isSuccess)
        assertTrue(HardwarePayload.parse("a".repeat(HardwarePayload.BLE_MAX_BYTES + 1), null, HardwarePayload.BLE_MAX_BYTES).isFailure)
        // multi-byte characters count as bytes, not chars
        assertTrue(HardwarePayload.parse("é".repeat(300), null, HardwarePayload.BLE_MAX_BYTES).isFailure)
        assertTrue(HardwarePayload.parse("00".repeat(HardwarePayload.USB_MAX_BYTES), "hex", HardwarePayload.USB_MAX_BYTES).isSuccess)
        assertTrue(HardwarePayload.parse("00".repeat(HardwarePayload.USB_MAX_BYTES + 1), "hex", HardwarePayload.USB_MAX_BYTES).isFailure)
    }

    @Test fun displayTextStripsControlCharacters() = runBlocking<Unit> {
        assertEquals("a\n\uFFFDb", HardwarePayload.toDisplayText(byteArrayOf('a'.code.toByte(), 10, 0x07, 'b'.code.toByte())))
    }

    @Test fun safPathRejectsTraversal() = runBlocking<Unit> {
        assertEquals(emptyList<String>(), SafPath.segments(null).getOrThrow())
        assertEquals(emptyList<String>(), SafPath.segments("/").getOrThrow())
        assertEquals(listOf("docs", "2024", "a b.txt"), SafPath.segments("/docs//2024/a b.txt/").getOrThrow())
        listOf("..", "a/../b", "../etc", "a/./b", ".", "a\\b", "a\u0000b", "a/b\nc").forEach {
            assertTrue("should reject $it", SafPath.segments(it).isFailure)
        }
        assertTrue(SafPath.segments("x".repeat(256)).isFailure)
        assertTrue(SafPath.segments((1..33).joinToString("/") { "d" }).isFailure)
    }

    @Test fun usbIdsParseAndFormat() = runBlocking<Unit> {
        assertEquals(0x2341 to 0x0043, UsbIds.parse("2341:0043"))
        assertEquals(0x2341 to 0x43, UsbIds.parse("0x2341:0x43"))
        assertNull(UsbIds.parse("2341"))
        assertNull(UsbIds.parse("zzzz:0001"))
        assertNull(UsbIds.parse("12345:0001"))
        assertEquals("2341:0043", UsbIds.format(0x2341, 0x43))
        assertEquals("2341:0043 (Arduino)", HardwareToolPolicy.usbLabelFor(0x2341, 0x43))
    }

    @Test fun reportsUnsupportedSerialChips() = runBlocking<Unit> {
        listOf(0x0403, 0x1A86, 0x10C4, 0x067B).forEach {
            assertTrue(UsbIds.unsupportedChipMessage(it)!!.contains("not supported yet"))
        }
        assertNull(UsbIds.unsupportedChipMessage(0x2341))
    }

    @Test fun expandsShortBluetoothUuids() = runBlocking<Unit> {
        assertEquals("0000180f-0000-1000-8000-00805f9b34fb", BleUuids.parse("180F").getOrThrow().toString())
        assertEquals("0000180f-0000-1000-8000-00805f9b34fb", BleUuids.parse("0x180f").getOrThrow().toString())
        assertEquals("6e400001-b5a3-f393-e0a9-e50e24dcca9e", BleUuids.parse("6E400001-B5A3-F393-E0A9-E50E24DCCA9E").getOrThrow().toString())
        assertTrue(BleUuids.parse("nope").isFailure)
        assertTrue(BleUuids.parse(null).isFailure)
    }

    @Test fun hardwareToolsAreClassifiedForCards() = runBlocking<Unit> {
        assertEquals(ToolRisk.SAFE, ToolPermissionPolicy.riskOf(HardwareToolNames.LIST_DEVICES))
        listOf(
            "usb_serial_open", "usb_serial_write", "usb_serial_read", "usb_serial_close",
            "browse_storage", "read_storage_file", "ble_scan", "ble_read", "ble_write"
        ).forEach { assertEquals("$it must ask", ToolRisk.ASK, ToolPermissionPolicy.riskOf(it)) }
        assertEquals(9, HardwareToolNames.ASK.size)
        assertFalse(HardwareToolNames.LIST_DEVICES in HardwareToolNames.ASK)
    }

    @Test fun cardWordingNamesTheDevice() = runBlocking<Unit> {
        HardwareSessionInfo.usbLabel = HardwareToolPolicy.usbLabelFor(0x2341, 0x43)
        val detail = ToolPermissionPolicy.detailOf("usb_serial_write", """{"data":"hello"}""") { _, _ -> null }
        assertEquals("Write 5 bytes to USB device 2341:0043 (Arduino).", detail)
        assertEquals("Write 2 bytes to USB device 2341:0043 (Arduino).",
            ToolPermissionPolicy.detailOf("usb_serial_write", """{"data":"0a1b","encoding":"hex"}""") { _, _ -> null })
        assertEquals("USB serial write", ToolPermissionPolicy.titleOf("usb_serial_write"))
        assertTrue(ToolPermissionPolicy.detailOf("ble_write", """{"address":"AA:BB:CC:DD:EE:FF","characteristic":"2A06","data":"01","encoding":"hex"}""") { _, _ -> null }
            .contains("AA:BB:CC:DD:EE:FF"))
        assertTrue(ToolPermissionPolicy.detailOf("browse_storage", "not json") { _, _ -> null }.contains("USB drive"))
        assertNotNull(ToolPermissionPolicy.detailOf("usb_serial_open", """{"device":"2341:0043","baud":9600}""") { _, _ -> null }
            .takeIf { it.contains("2341:0043") && it.contains("9600") })
    }
}
