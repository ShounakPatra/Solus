---
name: ble-sensors
description: Find Bluetooth LE devices and read standard sensor values such as battery level or temperature. Use when the user wants to scan for BLE sensors or read a GATT characteristic.
version: 1.0
---
# BLE sensors

Hardware tools must be enabled; every call asks the user first.

1. Scan with ble_scan (about 5 seconds) and show the devices found with their addresses.
2. Read a value with ble_read using the address, service UUID and characteristic UUID. Common ones: battery 180F / 2A19 (percent), temperature 1809 / 2A1C, heart rate 180D / 2A37.
3. Decode the returned bytes for the user (for example battery is one byte, 0 to 100). Say which bytes you used.
4. Use ble_write only when the user asks, and repeat the payload back before sending.
5. To scan and read in one go, run_javascript can import "ble-sensors/lib/ble.js" and call `await solus.require("ble-sensors/lib/ble.js").battery({address: "AA:BB:CC:DD:EE:FF"})`.
