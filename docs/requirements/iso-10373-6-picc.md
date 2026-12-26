# ISO/IEC 10373-6 — PICC (card) test methods (requirements digest)

Source: ISO/IEC 10373-6:2025 (Fifth edition). A **digest written in our own words**, with official clause numbers as bare references. The terms, the legend of the last column, the apparatus and the PXD modes are in [iso-10373-6.md](iso-10373-6.md); the reader tests are in [iso-10373-6-pcd.md](iso-10373-6-pcd.md).

> Card state machines (in [emv-picc-digital.md](emv-picc-digital.md)): [Type A](emv-picc-digital.md#sm-a) · [Type B](emv-picc-digital.md#sm-b) · [block protocol](emv-picc-digital.md#sm-block). Activation [sequence](iso-10373-6.md#sm-seq-a).

## ISO/IEC 14443-1 — physical / field (analog)

| Test (own words) | Clause (Annex O ref) | Layer | Sim via signal_gen? |
|---|---|---|---|
| Antenna size and declared PICC class check. | O.2.2 / 14443-1 Annex A | physical | no |
| PICC survives and still works after exposure to the alternating magnetic field. | 6.2.1 | analog | no (physical field) |

## ISO/IEC 14443-2 — RF signal interface (analog)

| Test (own words) | Clause | Layer | Sim via signal_gen? |
|---|---|---|---|
| PICC load-modulation transmission amplitude is high enough across field strengths. | 7.2.1 | analog | partial (level knob) |
| PICC electromagnetic-disturbance (EMD) level stays low, and low-EMD timing is met. | 7.2.2 | analog | no |
| PICC correctly receives reader modulation (reception) across conditions. | 7.2.3 | analog | partial |
| PICC resonance frequency is within range. | 7.2.4 | analog | no |
| PICC maximum loading effect on the reader antenna is within limits. | 7.2.5 | analog | no |
| PICC operates over the required operating field-strength range (Hmin..Hmax). | 7.2.6 | analog | partial (level knob) |

## ISO/IEC 14443-3 — initialization and anticollision (digital)

| Test (own words) | Clause | Layer | Sim via signal_gen? |
|---|---|---|---|
| Measuring timing (continuous monitoring of the PICC's frames). | G.1.7 | digital | yes |
| Type A polling behaviour. | G.3.2 | digital | yes |
| Type A state-machine transitions are correct. | G.3.3 | digital | yes |
| Type A anticollision (cascade, BCC, SAK) handled correctly. | G.3.4 | digital | yes |
| Frame delay time PICC→PCD and start-up frame guard time honoured. | G.3.8 | digital/timing | yes |
| Type B polling behaviour. | G.4.2 | digital | yes |
| PICC framing and bit-rate capability as advertised. | G.4.3 | digital | yes |
| Type B state-machine transitions are correct. | G.4.4 | digital | yes |
| Type B anticollision (slot handling, ATQB) handled correctly. | G.4.5 | digital | yes |
| ATTRIB handling. | G.4.6 | digital | yes |
| Maximum frame size handling (FSCI/FSDI). | G.4.7 | digital | yes |
| TR2 and start-up frame guard time (Type B) handled. | G.4.8 | digital/timing | yes |
| PICC that supports both Type A and Type B behaves correctly. | G.5.7 | digital | yes |
| RFU fields/values are ignored as required. | G.1.6 | digital | partial |

## ISO/IEC 14443-4 — transmission protocol (digital)

| Test (own words) | Clause | Layer | Sim via signal_gen? |
|---|---|---|---|
| PPS request handled. | G.3.6 | digital | yes |
| FSD handled. | G.3.7 | digital | yes |
| PICC bit-rate capability. | G.3.9 | digital | yes |
| PICC reaction to a set of 14443-4 protocol scenarios. | G.5.2 | digital | yes |
| PICC error detection (bad CRC/parity → correct reaction). | G.5.3 | digital | yes (needs driven error) |
| PICC reaction to CID. | G.5.4 | digital | yes |
| PICC reaction to NAD. | G.5.5 | digital | yes |
| PICC reaction to S(PARAMETERS) blocks. | G.5.6 | digital | yes |
| Frame-format selection (error-correction framing). | L.1.2 | digital | partial |
| Error-correction mechanism. | L.2.2 | digital | partial |
| PICC reaction to 14443-4 scenarios with error correction active. | L.3.1 | digital | partial |
| Bit-rate reduction during chaining with error correction active. | L.3.2 | digital | partial |

## EMVCo counterpart

- The EMVCo **PICC Digital Test Cases** (CAxxx/CBxxx/CCxxx) implement the ISO 14443-3/-4 PICC method clauses in Annex G (and L) — e.g. anticollision (G.3.4/G.4.5), RATS/ATS & PPS (G.3.6), FSD (G.3.7), error detection (G.5.3), CID/NAD (G.5.4/G.5.5), timing (G.1.7/G.3.8/G.4.8).
