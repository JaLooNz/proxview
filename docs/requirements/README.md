# Conformance test requirements

Decoded requirements for the ISO/IEC 10373-6 and EMVCo Contactless L1 test suites, and how this
project's conformance evaluator and signal-generator harness cover them. Requirements are written in
our own words with official test-case IDs / clauses as bare references; no spec text is reproduced.

## Documents

| File | What it holds |
|---|---|
| [architecture.md](architecture.md) | System architecture diagram: specs -> requirements -> evaluator -> harness -> app, and the PICC/PCD flow. |
| [coverage-comparison.md](coverage-comparison.md) | Cross-spec comparison: coverage area × spec, how the requirements differ, and a **diagram index**. Start here. |
| [emv-picc-digital.md](emv-picc-digital.md) | EMVCo PICC Digital (card under test) — CA/CB/CC families + **4 state machines** (Type A, Type B, block protocol, EMV polling). |
| [emv-pcd-l1-tmae.md](emv-pcd-l1-tmae.md) | EMVCo PCD L1 TMAE (terminal timing-measurement accuracy) — the `PA001.xy` case. |
| [emv-pcd-analogue.md](emv-pcd-analogue.md) | EMVCo PCD Analogue (reader RF under test) — ~45 cases, mostly real-bench-only. |
| [iso-10373-6.md](iso-10373-6.md) | ISO/IEC 10373-6, what card and reader tests share: terms, apparatus, a Type A activation sequence, PXD modes. |
| [iso-10373-6-picc.md](iso-10373-6-picc.md) | ISO/IEC 10373-6 **card** (PICC) test methods, analog + digital. |
| [iso-10373-6-pcd.md](iso-10373-6-pcd.md) | ISO/IEC 10373-6 **reader** (PCD) test methods, analog + digital, + **2 state machines**. |
| [fpga-cross-check.md](fpga-cross-check.md) | What the spy sniffer FPGA exposes vs what the suite needs, and the FPGA changes that would close the gap. |
| [beyond-spec-pcd.md](beyond-spec-pcd.md) | Exception tests of the **reader** beyond the specs: abnormal card answers, signs of a crash or overflow, how to produce them. |

## The implemented evaluator

`core/src/commonMain/kotlin/proxview/core/conformance/Conformance.kt` runs **114 digital conformance
cases** over a captured trace, each tagged with its **actor** (PICC / PCD / both) and an **official
reference** (CA/CB/CC, ISO clause, or EMV book). Split: 42 PICC (card), 53 PCD (reader, incl. the ISO
Annex H group and 14 beyond-spec cases), 19 both. Shown in the app's **Tests** tab with the actor and reference per case; verified
by 200 core tests, including 96 on synthetic good/bad exchanges built in the device's trace format.

Verdicts: **Pass / Fail / Not seen / Active test** (the last needs a stimulus the capture doesn't carry).
A clean phone-payment trace passes all ~48 of its applicable cases.

## The harnesses (tools/pm5_sniff_sim)

- `make_trace.sh` — runs the Verilated FPGA sniffer for a scripted exchange and writes a `.trace` to open
  in the Tests tab (digital, end-to-end through the real FPGA Verilog).
- `analog_tests.sh` — sweeps carrier offset (ppm), modulation level and noise through the FPGA sniffer to
  exercise the analog **robustness envelope**.

## Scope boundary

Digital methods (ISO Annex G/H, EMVCo PICC-Digital, the digital half of TMAE) are drivable and gradable
here. Analog methods (ISO §6/§7, all of PCD-Analogue) need a calibrated RF bench; the harness only
approximates a robustness envelope. See `coverage-comparison.md` for the per-area Y/~/N feasibility.
