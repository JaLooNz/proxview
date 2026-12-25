# PCD Analogue Test Cases — requirements (decoded)

Source: EMVCo *Contactless Terminal Level 1 Type Approval — PCD Analogue Test Bench and Test Case Requirements*, v4.0a Draft 1 (Nov 2026). **Actor: PCD (reader) under test; the bench is a reference/analog PICC.** This is the **analog layer**: it measures the reader's RF field and waveforms, not the protocol. Requirements below are restated in our own words; official test-case IDs are cited as bare references. No procedures, tables, or figures are reproduced.

## Test-case ID scheme

`Z L C N . x . y . z r f` where **Z** = TAB (both types) / TA (Type A) / TB (Type B); **L** = 1 (Level 1); **C** = category (1 RF power, 2 signal interface PCD→PICC, 3 signal interface PICC→PCD, 4 sequence / frame / bit-coding, 5 IQ demodulation); **N** = test number; **x** = antenna (0 = ISO/IEC 10373-6 Calibration Coil 1, 1–3 = reference PICC, 5 = IQ PICC); **y** = load (0 = Calibration Coil 1, 1 = non-linear NLZ, 2 = high-linear HLZ, 3 = low-linear LLZ); **z,r,f** = position label points in the operating volume.

A note on the "Sim?" column: our `signal_gen` (tools/pm5_sniff_sim) models **carrier-frequency offset (ppm), modulation/card level, and noise**, and the Verilated FPGA sniffer decodes the frames. So the harness can **exercise an analog condition and check that frames still decode**, but it cannot **measure a real reader's** field strength, waveform shape, or phase. "no" = needs a real analog bench (calibrated antenna, oscilloscope, IQ equipment); "partial" = the harness can approximate the condition on the capture chain; "yes" = fully observable from a decoded trace (really a digital/timing check living in the analog doc).

## Category 1 — Radio frequency power (TAB1xx, both types)

| ID | Requirement (own words) | Analog quantity | Sim? |
|----|-------------------------|-----------------|------|
| TAB111.x.1.zrf | The reader produces enough DC field (Vov) across the whole operating volume to power a card. | Unmodulated field amplitude (Vov) | no |
| TAB112.1.1.200 | The reader's carrier is 13.56 MHz within the ISO 14443-2 tolerance (±7 kHz). | Carrier frequency | partial (generator sets ppm; cannot measure a real reader) |
| TAB113.0.0.z00 | When the reader resets the field, the residual level stays low enough for long enough (tRESET). | Field-reset envelope/time | no |
| TAB114.0.0.200 | When the reader powers the field off, the residual level drops below the limit for the power-off time. | Power-off envelope/time | no |
| TAB115.0.0.z00 | A reader that supports extra technologies polls in the right order and leaves the field unmodulated between poll commands (suspend → WUPA → WUPB …). | Polling sequence/timing | yes (order/timing observable from a trace) |
| TAB116.0.0.z00 | Polling-loop field behaviour (field left clean between commands / at the expected cadence). | Polling envelope/timing | partial |
| TAB117 | Frame-delay-time behaviour of the reader (FDT_A,PICC) at the analog level. | Frame delay time | partial (timing observable) |

## Category 2 — PCD→PICC signal interface, Type A modulation waveform (TA12x)

These measure the shape of the reader's 100%-ASK Type A modulation.

| ID | Requirement (own words) | Analog quantity | Sim? |
|----|-------------------------|-----------------|------|
| TA121.x.y.z00 | Modulation depth / lower envelope level (V1, V2) of the Type A pause is within limits. | Modulation index / levels | no |
| TA122.x.y.z00 | Rise time of the Type A modulation edge is within limits. | Edge rise time | no |
| TA123.x.y.z00 | Fall time of the Type A modulation edge is within limits. | Edge fall time | no |
| TA124.x.y.z00 | Overshoot/ringing level after the Type A edges stays within limits. | Overshoot / ringing | no |
| TA125.x.y.z00 | Monotonic decrease of the envelope during the pause (no non-monotonic dip). | Envelope monotonicity | no |
| TA127.x.y.z00 | Further Type A waveform-shape limit (ringing / settling) across loads and positions. | Waveform shape | no |
| TA128.x.y.z00 | Overshoot after a rising edge is within limits. | Overshoot after rising edge | no |
| TA129.x.y.z00 | Undershoot after a rising edge is within limits. | Undershoot after rising edge | no |

## Category 2 — PCD→PICC signal interface, Type B modulation waveform (TB12x)

These measure the reader's Type B ASK modulation (≈10% index).

| ID | Requirement (own words) | Analog quantity | Sim? |
|----|-------------------------|-----------------|------|
| TB121.x.y.z00 | Type B modulation index is within limits. | Modulation index | no |
| TB122.x.y.z00 | Type B rise time within limits. | Edge rise time | no |
| TB123.x.y.z00 | Type B fall time within limits. | Edge fall time | no |
| TB124.x.y.z00 | Type B overshoot after an edge within limits. | Overshoot | no |
| TB125.x.y.z00 | Type B undershoot after an edge within limits. | Undershoot | no |
| TB126.x.y.z00 | Type B settling / ringing level within limits. | Ringing | no |
| TB127.x.y.z00 | Further Type B envelope-shape limit across loads/positions. | Waveform shape | no |

## Category 3 — PICC→PCD signal interface (load-modulation reception, TA13x / TB13x)

These check that the reader can **receive** a card's load modulation across loads and positions (each subcase may be run up to six times).

| ID | Requirement (own words) | Analog quantity | Sim? |
|----|-------------------------|-----------------|------|
| TA131–TA138 (.x.1.zrf) | The reader correctly receives Type A load modulation of defined amplitude at each position/load (non-linear, high-linear, low-linear loads; reference PICCs). | Load-modulation amplitude sensitivity | partial (card-level sweep on the capture chain; cannot test a real reader's receiver) |
| TB131–TB138 (.x.1.zrf) | The reader correctly receives Type B load modulation of defined amplitude at each position/load. | Load-modulation amplitude sensitivity | partial |

## Category 4 — Sequence / frame / bit-level coding (TA14x / TB14x)

Bit-level timing of the reader's commands — the most sniffer-feasible analog-adjacent group.

| ID | Requirement (own words) | Analog quantity | Sim? |
|----|-------------------------|-----------------|------|
| TA14x (WUPA bit rate) | The reader sends Type A commands at 106 kbit/s within tolerance. | Bit rate | yes (from trace frame durations) |
| TA14x (WUPA bit coding) | The reader's Type A bit coding (pause positions / bit boundaries) is correct. | Bit boundary timing | partial |
| TA14x (FDT_A cursors) | Frame delay time from reader frame to the expected card answer window. | FDT | yes (from trace timestamps) |
| TB14x (WUPB bit rate) | The reader sends Type B commands at 106 kbit/s within tolerance. | Bit rate | yes |
| TB14x (WUPB bit coding / first byte) | Type B SoS/EoS, EGT and bit boundaries are correct. | Bit boundary timing | partial |

## Category 5 — IQ demodulation (TA15x / TB15x)

| ID | Requirement (own words) | Analog quantity | Sim? |
|----|-------------------------|-----------------|------|
| TA15x / TB15x | IQ-demodulation characteristics of the reader's field and modulation (amplitude/phase in the IQ plane). | IQ amplitude/phase | no (needs IQ test equipment) |

## Feasibility summary for the signal-generator harness

- **Feasible to approximate now** (already demonstrated by `tools/pm5_sniff_sim/analog_tests.sh`): carrier-frequency-offset tolerance, bit-rate/timing (FDT), load-modulation amplitude sensitivity, polling-sequence order/timing. These exercise the **capture chain**, not a real reader.
- **Not feasible from a sniffer** (need a real analog bench — calibrated antenna, oscilloscope, IQ equipment): absolute field strength / Vov, field reset and power-off envelopes, all modulation-waveform shape measurements (rise/fall/overshoot/undershoot/modulation index), and IQ demodulation.

**Bottom line:** this whole suite tests a *real PCD's* RF analog behaviour and is out of scope for a passive sniffer. The signal-generator harness can only drive analog *conditions* and confirm the sniffer/decoder still reads frames — useful as a robustness suite, not as PCD analog type approval.
