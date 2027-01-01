# Arduino Uno and Nano basics

## Boards at a glance
- **Uno R3:** ATmega328P, 5 V logic, 16 MHz, 32 KB flash, 2 KB RAM, USB-B.
- **Nano:** same ATmega328P and speed, smaller breadboard-friendly board, mini or micro USB. It adds analog-only inputs A6 and A7.
- Power: USB 5 V, or 7 to 12 V into VIN or the barrel jack on the Uno. The 3.3 V pin supplies at most about 50 mA.

## Pins (Uno)
- Digital: D0 to D13. D0 (RX) and D1 (TX) are the hardware serial pins shared with USB; avoid them while using the serial monitor.
- PWM output (`analogWrite`, 0 to 255) on D3, D5, D6, D9, D10, D11.
- Analog inputs: A0 to A5, 10-bit (`analogRead` gives 0 to 1023, which for a 5 V reference is about 4.9 mV per step). They can also act as digital pins.
- I2C: SDA on A4, SCL on A5. SPI: SS D10, MOSI D11, MISO D12, SCK D13.
- External interrupts: D2 and D3 with `attachInterrupt(digitalPinToInterrupt(pin), isr, mode)`.
- Built-in LED: D13 (`LED_BUILTIN`).

## Electrical limits
- Recommended maximum around 20 mA per I/O pin (absolute maximum 40 mA); about 200 mA total across the chip.
- Always use a series resistor with an LED (see electronics-formulas). Drive motors, relays and strips through a transistor or driver with a flyback diode, never directly from a pin.
- Do not connect a 5 V output to a 3.3 V input without a level shifter or divider.

## Program skeleton
```cpp
const int ledPin = 13;
void setup() {
  pinMode(ledPin, OUTPUT);
  Serial.begin(115200);
}
void loop() {
  digitalWrite(ledPin, HIGH); delay(500);
  digitalWrite(ledPin, LOW);  delay(500);
}
```
Inputs: `pinMode(pin, INPUT_PULLUP)` uses the internal pull-up of about 20 to 50 kOhm, so a button to ground reads LOW when pressed.

## Serial basics
- `Serial.begin(baud)` in `setup`; both sides must use the same baud rate (9600 and 115200 are common). Format is 8N1 by default: 8 data bits, no parity, 1 stop bit.
- Send: `Serial.print(x)`, `Serial.println(x)`; read: `Serial.available()` returns the bytes waiting, then `Serial.read()` returns one byte, or -1 if none.
- Read a line: `String s = Serial.readStringUntil('\n');`. Prefer fixed-size buffers over `String` for long-running sketches to avoid heap fragmentation.
- Use a line-based protocol such as `LED 1\n` and reply `OK\n` so a computer or phone can parse it easily.
- Opening the serial port from a computer resets most Uno and Nano boards (DTR toggles reset), so wait about two seconds after connecting.

## Timing without delay
```cpp
unsigned long last = 0;
void loop() {
  if (millis() - last >= 1000) { last += 1000; /* do work */ }
}
```
`millis()` overflows after about 49.7 days; the subtraction pattern above handles that.

## Troubleshooting
- Upload fails: check the board and port selection, close other serial programs, try another cable (some are charge only).
- Garbage characters: baud rates differ.
- Random resets: power dips from motors or servos; use a separate supply with a common ground.
