---
name: arduino-serial
description: Talk to an Arduino, ESP32 or Pico over USB serial. Use when the user wants to send commands to a board, read its output or debug a serial sketch.
version: 1.0
---
# Arduino serial

Hardware tools must be enabled; every call asks the user first.

1. Call list_connected_devices to see attached boards. Only CDC-ACM boards work (Arduino Uno R4, Leonardo, ESP32-S2/S3, Pico). FTDI, CH340 and CP210x are not supported yet.
2. Open the port with usb_serial_open (default 115200 baud), then use usb_serial_write and usb_serial_read. Always close it with usb_serial_close.
3. Match the sketch: lines end with a newline and the baud rate must equal Serial.begin in the sketch.
4. For a write then read in one go, run_javascript can import this skill's helper with imports ["arduino-serial/lib/serial.js"] and use `const serial = solus.require("arduino-serial/lib/serial.js");` then `return await serial.query({data: "STATUS\n"});`.
5. Report what was sent and what came back. Never send commands the user did not ask for.
