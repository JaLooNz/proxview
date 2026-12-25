# Conformance test system — architecture

How the pieces built in this folder fit together: the specs are decoded to requirements, the requirements
become a digital evaluator, and the signal generator + FPGA sniffer feed it traces (alongside real
captures). See [README.md](README.md) for the file index and [coverage-comparison.md](coverage-comparison.md)
for what each spec covers.

```mermaid
flowchart TD
    subgraph specs[Specs decoded]
        S1[ISO/IEC 10373-6<br/>methods, Annex G/H]
        S2[EMVCo PICC Digital<br/>CA/CB/CC]
        S3[EMVCo PCD L1 TMAE<br/>PA001]
        S4[EMVCo PCD Analogue<br/>TAB/TA/TB]
    end
    specs --> REQ[requirements docs<br/>own words + official IDs]
    REQ --> EVAL[Conformance.kt<br/>113 cases, PICC / PCD tagged]
    REQ -.->|comparison| CMP[coverage-comparison.md]

    subgraph harness[tools/pm5_sniff_sim]
        SG[signal_gen<br/>ppm, level, noise, plan]
        FP[Verilated FPGA sniffer<br/>fpga_pm5_hf]
        DE[decoder to .trace]
        SG --> FP --> DE
    end
    CHK[fpga-cross-check.md<br/>amplitude side-channel] -.->|change needed| FP

    DE -->|make_trace.sh| EVAL
    SG -->|analog_tests.sh| ENV[analog robustness envelope]
    REAL[real capture / live sniff] --> EVAL
    EVAL --> TAB[App Tests tab<br/>Pass / Fail / Not seen / Active]
```

## PICC vs PCD test flow

The same captured trace drives both actors; a case is judged against whichever device it tests.

```mermaid
flowchart LR
    CAP[captured trace] --> P[parse and decode frames]
    P --> PICC[PICC cases<br/>card answers, ATQA/SAK/ATS, FDT/FWT, decision]
    P --> PCD[PCD cases<br/>polling, RATS, guard times, WTX grant, recovery]
    P --> BOTH[shared<br/>CRC, parity, PCB, chaining, frame size]
    PICC --> V[verdict per case + official reference]
    PCD --> V
    BOTH --> V
```

## What is and is not covered here

- **Digital, drivable + gradable:** ISO Annex G (PICC) and H (PCD), EMVCo PICC-Digital, the digital half of
  TMAE. These are the 85 implemented ISO and EMVCo cases and the "yes" rows of the coverage matrix. The other
  28 of the 113 cases are 12 for FeliCa and 16 for exception handling beyond the specifications: 3 of the card and
  13 of the reader, see [beyond-spec-pcd.md](beyond-spec-pcd.md).
- **Analog, robustness only:** the signal generator's ppm / level / noise knobs exercise an envelope
  (`analog_tests.sh`) but cannot measure calibrated RF quantities.
- **Out of scope here:** absolute field strength, modulation-waveform shape, resonance, IQ, and the live
  TMAE measurement — real-bench and real-terminal territory (see [fpga-cross-check.md](fpga-cross-check.md)
  for the one FPGA change — an amplitude side-channel — that would make the analog-adjacent metrics real).
