# Test coverage comparison — ISO/IEC 10373-6 and the EMVCo L1 suites

A cross-reference of the four decoded specs: what each covers, whose device it tests, which layer,
and how their requirements differ. Built from the per-spec digests in this folder
(`emv-picc-digital.md`, `emv-pcd-l1-tmae.md`, `emv-pcd-analogue.md`, `iso-10373-6-picc.md`, `iso-10373-6-pcd.md`); official IDs are bare
references, no spec text is reproduced.

## State-machine diagrams

The protocol state machines the test families walk (all render on GitHub):

| Diagram | Side | Where |
|---|---|---|
| Type A card states (CA families) | PICC | [emv-picc-digital.md#sm-a](emv-picc-digital.md#sm-a) |
| Type B card states (CB families) | PICC | [emv-picc-digital.md#sm-b](emv-picc-digital.md#sm-b) |
| Block protocol (CC families) | both | [emv-picc-digital.md#sm-block](emv-picc-digital.md#sm-block) |
| EMV polling & activation | PCD→PICC | [emv-picc-digital.md#sm-emv-poll](emv-picc-digital.md#sm-emv-poll) |
| PCD activation & protocol (Annex H) | PCD | [iso-10373-6-pcd.md#sm-pcd](iso-10373-6-pcd.md#sm-pcd) |
| Reader error recovery / WTX | PCD | [iso-10373-6-pcd.md#sm-pcd-recovery](iso-10373-6-pcd.md#sm-pcd-recovery) |
| Type A activation sequence | both | [iso-10373-6.md#sm-seq-a](iso-10373-6.md#sm-seq-a) |

## 1. The four suites at a glance

| Spec | Device under test (DUT) | Bench plays | Layer | Scope | Size |
|---|---|---|---|---|---|
| **ISO/IEC 10373-6** | PICC **and** PCD (and PXD) | reference PICC / PCD apparatus | analog **and** digital | the base *test methods* for ISO 14443-1/-2/-3/-4 | ~72 methods (Annex G PICC-digital, H PCD-digital, §6/§7 analog, O = plan) |
| **EMVCo PICC Digital** | **PICC** (card) | reference PCD ("Lower Tester") | digital | card conformance + EMV polling/activation/transaction | ~60 families (CA×32, CB×16, CC×12), ~100 scenarios |
| **EMVCo PCD Analogue** | **PCD** (reader) | analog reference PICC + RF apparatus | **analog** | reader RF field & waveform | ~45 cases (RF power, waveform, reception, bit-coding, IQ) |
| **EMVCo PCD L1 TMAE** | **PCD** (terminal) | reference PICC + in-terminal Loop-Back app | digital (timing) | terminal's own timing-**measurement** accuracy | 1 parameterised case (`PA001.xy`), Type A only |

Key difference in **role**: in the PICC suite the card is the DUT and the bench drives it; in all three
PCD suites the reader is the DUT and the bench answers as a card. ISO 10373-6 defines both directions
and is the method both EMVCo sides build on.

## 2. Coverage matrix by area

`✓` = covered as pass/fail; `(a)` = analog-layer; `(d)` = digital-layer; `—` = not in scope.
"Harness" = can our `signal_gen` + Verilated-FPGA-sniffer + ProxView evaluator exercise it:
**Y** fully, **~** robustness-envelope only, **N** needs physical apparatus.

| Coverage area | ISO 10373-6 | PICC Digital | PCD Analogue | PCD L1 TMAE | Harness |
|---|---|---|---|---|---|
| RF field strength / power (Vov, Hmin–Hmax) | ✓(a) PICC+PCD | — | ✓ TAB111 | — | N |
| Carrier frequency 13.56 MHz ± tol | ✓(a) | — | ✓ TAB112/117 | — | ~ (ppm knob) |
| Field reset / power-off envelope & timing | ✓(a) | via CA233/CB233/CC233(d) | ✓ TAB113/114 | — | N / ~(digital reset) |
| Modulation index & waveform shape (rise/fall/overshoot) | ✓(a) §7.1 | — | ✓ TA12x/TB12x | — | N |
| Load-modulation **transmission** (PICC side) | ✓(a) 7.2.1 | — | — | — | ~ (level knob) |
| Load-modulation **reception** (PCD side) | ✓(a) §7.1 | — | ✓ TA13x/TB13x | — | ~ |
| IQ demodulation | — | — | ✓ TA15x/TB15x | — | N |
| EMD (electromagnetic disturbance) | ✓(a) 7.2.2 | — | — | — | N |
| Resonance / antenna loading | ✓(a) 7.2.4/7.2.5 | — | — | — | N |
| Bit rate / bit coding (106 kbit/s) | ✓(d) | inside CA/CB basic | ✓ TA14x/TB14x | — | Y (from trace) |
| [Type A anticollision state machine](emv-picc-digital.md#sm-a) | ✓(d) G.3.3/4 | ✓ CA116–118 | — | — | Y |
| [Type B anticollision / ATTRIB](emv-picc-digital.md#sm-b) | ✓(d) G.4.4–6 | ✓ CB116 | — | — | Y |
| REQA/REQB handling | ✓(d) | ✓ CA130/CB130 | — | — | Y |
| RATS / ATS / PPS | ✓(d) G.3.6 | ✓ CA120–122 | — | — | Y |
| FSD / FSC / max frame size | ✓(d) G.3.7/G.4.7 | ✓ CC110/CC120 | — | — | Y |
| CID / NAD handling | ✓(d) G.5.4/5 | ✓ (CC families) | — | — | Y |
| [Block protocol I/R/S, chaining](emv-picc-digital.md#sm-block) | ✓(d) G.5.2 | ✓ CC101–245 | — | — | Y |
| [Error detection / recovery (bad CRC, out-of-state)](iso-10373-6-pcd.md#sm-pcd-recovery) | ✓(d) G.5.3 | ✓ CA2xx/CB2xx/CC2xx | — | — | Y (driven) / ~ |
| S(WTX) / waiting-time extension | ✓(d) H.4.3 | ✓ CC207 | — | — | Y |
| Frame-delay / guard / start-up times (budget) | ✓(d) G.1.7/G.3.8 | ✓ CA001/CA010/CB010/CB015/CB021 | ✓ TA139 (analog) | — | Y |
| [Polling sequence & cadence](emv-picc-digital.md#sm-emv-poll) | ✓(d) G.3.2/H.4.2 | ✓ CC001 | ✓ TAB115/116 | — | Y |
| PICC reset / re-activation | ✓(d) | ✓ CA233/CB233/CC233 | — | — | ~ |
| EMV transaction (PPSE → GPO → AC decision) | — | ✓ CC001 + EMV books | — | — | Y |
| Terminal **timing-measurement accuracy** | — | — | — | ✓ PA001.xy | ~ (bench side only) |
| Error-correction framing (high bit rate) | ✓(d) L / Annex I | — | — | — | ~ |

## 3. How the requirements differ

- **Who is judged.** PICC Digital grades the *card's* answers and their timing; PCD Analogue and
  TMAE grade the *reader's* RF output and its measurement function. ISO 10373-6 defines both and the
  EMVCo suites each take one direction of it.
- **Analog vs digital.** ISO 10373-6 and PCD Analogue carry the analog requirements (field strength,
  modulation index, waveform edges, resonance, IQ) that a protocol trace cannot show. PICC Digital
  and TMAE are digital — frames, state machines, and timing budgets — all observable from a trace.
- **EMVCo adds on top of ISO.** The EMVCo PICC suite layers EMV-specific behaviour (the contactless
  polling loop, PPSE selection, GPO, cryptogram decision, presence check) and EMV default timings
  (SFGT, FDT_PCD, EGT_PCD, SoS/EoS constants) over the ISO 14443 methods; ISO 10373-6 itself stops at
  14443 conformance.
- **Error handling is a whole sub-family in EMVCo PICC** (CA2xx/CB2xx/CC2xx: a bad or out-of-state
  frame injected in every protocol state), where ISO folds it into single clauses (G.5.3, H.4.4).
- **TMAE is unique** — it is not a conformance test at all but a check that the terminal can *measure*
  contactless timing accurately; it has no ISO or PICC-Digital counterpart.
- **Type coverage.** PICC Digital and PCD Analogue cover both Type A and Type B fully; TMAE v1.0a
  defines Type A only. ISO 10373-6 covers A, B and the PXD modes.

## 4. What this project's harness covers

- **Digital (ISO Annex G/H, PICC-Digital, the digital half of TMAE):** drivable by the signal
  generator and gradable by the ProxView conformance evaluator from a decoded trace — the "Y" rows,
  and the 85 ISO and EMVCo cases already implemented in `Conformance.kt`, each tagged PICC/PCD with its reference.
- **Analog (ISO §6/§7, all of PCD Analogue):** the generator's ppm / level / noise knobs exercise a
  **robustness envelope** (`analog_tests.sh`) — the "~" rows — but calibrated pass/fail (field in A/m,
  modulation index %, resonance, IQ) needs real RF apparatus (the "N" rows) and is out of scope for a
  sniffer.
- **Not feasible here:** the PCD-Analogue waveform/field cases and the live TMAE measurement, which
  require a real reader and an analog/timing bench.
