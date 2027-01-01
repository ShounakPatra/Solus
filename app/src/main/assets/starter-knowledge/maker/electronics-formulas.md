# Electronics formulas and quick references

## Ohm's law and power
- V = I x R, so I = V / R and R = V / I (volts, amperes, ohms).
- P = V x I = I^2 x R = V^2 / R (watts). Choose resistor power ratings at least twice the dissipated power.
- Example: 5 V across 220 ohms gives 22.7 mA and 0.11 W.

## Series and parallel
- Series resistors: R = R1 + R2 + ... Current is the same everywhere.
- Parallel resistors: 1/R = 1/R1 + 1/R2 + ..., and for two: R = R1 x R2 / (R1 + R2). Voltage is the same across each.
- Capacitors are the opposite: parallel adds (C = C1 + C2), series combines like resistors in parallel.

## Voltage divider
Vout = Vin x R2 / (R1 + R2), with R2 on the ground side.
- Example: 5 V with R1 = 10 k and R2 = 20 k gives 3.33 V, handy to bring 5 V down to a 3.3 V input.
- The load must be much larger than R2 (at least 10 times), or it changes the result.
- Do not use a divider to power anything: it wastes energy and drops voltage under load.

## LED resistor
R = (Vsupply - Vf) / I. Typical forward voltage Vf: red about 2.0 V, green about 2.1 to 3.0 V, blue and white about 3.0 to 3.3 V. Typical current 5 to 20 mA.
- Example: 5 V supply, red LED, 10 mA: (5 - 2.0) / 0.010 = 300 ohms, so use the next standard value (330 ohms).

## Pull-up and pull-down
A 4.7 k to 10 k resistor keeps an input at a known level. I2C lines usually need pull-ups of 2.2 k to 10 k to the supply voltage.

## RC time constant
tau = R x C. A capacitor charges to about 63 percent of the supply after one tau and to about 99 percent after five tau. Low-pass cutoff frequency f = 1 / (2 x pi x R x C).

## Resistor colour code (4 or 5 bands)
Digits: black 0, brown 1, red 2, orange 3, yellow 4, green 5, blue 6, violet 7, grey 8, white 9.
- 4 bands: digit, digit, multiplier, tolerance. 5 bands: digit, digit, digit, multiplier, tolerance.
- Multiplier is 10 to the power of the digit; gold is x0.1 and silver is x0.01.
- Tolerance: brown 1 percent, red 2 percent, green 0.5 percent, blue 0.25 percent, violet 0.1 percent, gold 5 percent, silver 10 percent.
- Example: yellow, violet, red, gold = 4, 7, x100, 5 percent = 4.7 k ohms.
- Standard E12 values per decade: 10, 12, 15, 18, 22, 27, 33, 39, 47, 56, 68, 82.

## Battery life
Hours = capacity (mAh) / average current (mA), then multiply by about 0.7 for real-world losses. A 1000 mAh cell at 20 mA average lasts about 35 hours.

## Safety
Never work on mains voltage without training. Check polarity of electrolytic capacitors and batteries, avoid shorting lithium cells, and disconnect power before rewiring.
