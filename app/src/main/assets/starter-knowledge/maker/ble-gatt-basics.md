# Bluetooth Low Energy: GATT basics

## Roles
- **Peripheral** (sensor, wearable) advertises and accepts a connection. **Central** (phone) scans and connects.
- **Advertising** packets announce the device name, service UUIDs and manufacturer data. Scanning needs no pairing.
- After connecting, devices use **GATT** (Generic Attribute Profile) to exchange data.

## GATT structure
- A device exposes **services**; each service holds **characteristics**; each characteristic has a **value** and optional **descriptors**.
- Every item has a UUID. Standard ones are 16-bit short forms of `0000xxxx-0000-1000-8000-00805F9B34FB` (the Bluetooth base UUID). Custom items use full 128-bit UUIDs that you generate yourself.
- Characteristic properties: **Read**, **Write** (with response), **Write without response**, **Notify** (the device pushes updates), **Indicate** (notify with acknowledgement).
- To receive notifications, write 0x0001 (notify) or 0x0002 (indicate) to the Client Characteristic Configuration descriptor, UUID 0x2902.

## Common assigned numbers
| Item | UUID | Notes |
|------|------|-------|
| Generic Access service | 0x1800 | Device name 0x2A00, appearance 0x2A01 |
| Generic Attribute service | 0x1801 | Service Changed 0x2A05 |
| Device Information service | 0x180A | Manufacturer 0x2A29, model 0x2A24, firmware 0x2A26 |
| Battery service | 0x180F | Battery Level 0x2A19: one byte, 0 to 100 percent |
| Heart Rate service | 0x180D | Measurement 0x2A37 (notify), body sensor location 0x2A38 |
| Environmental Sensing service | 0x181A | Temperature 0x2A6E, humidity 0x2A6F, pressure 0x2A6D |
| Current Time service | 0x1805 | Current Time 0x2A2B |

## Data formats
- Multi-byte values are **little-endian**.
- Temperature 0x2A6E: signed 16-bit, resolution 0.01 degrees C (a raw 2345 means 23.45 C).
- Humidity 0x2A6F: unsigned 16-bit, resolution 0.01 percent.
- Pressure 0x2A6D: unsigned 32-bit, resolution 0.1 Pa.
- Heart rate measurement starts with a flags byte; bit 0 says whether the rate is 8-bit (0) or 16-bit (1).

## Practical limits
- Default ATT MTU is 23 bytes, which leaves 20 bytes of payload; many phones negotiate up to 185 to 517. Split longer messages into chunks.
- Connection intervals of 7.5 ms to 4 s trade latency for battery life. Notifying once a second or slower saves power.
- Android needs Bluetooth permissions (BLUETOOTH_SCAN and BLUETOOTH_CONNECT on Android 12 and later), and scanning for nearby devices may also ask for location on older versions.
- Android's GATT operations are asynchronous and one at a time: wait for each callback before issuing the next read or write.
- Cache and reconnect: after disconnect, close the GATT object to avoid running out of connection slots.

## Debugging
Use a scanner app (for example nRF Connect) to see advertised services, read values and enable notifications before writing app code. Check UUID case and that the characteristic actually supports the property you request.
