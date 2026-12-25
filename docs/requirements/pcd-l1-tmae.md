# EMVCo PCD L1 — Timing Measurement Accuracy Evaluation (TMAE) — Requirements

Source: *EMV Contactless Terminal Level 1 Type Approval — PCD Timing Measurement
Accuracy Evaluation Test Cases*, v1.0a (July 2026). Requirements below are
restated in our own words; the bracketed codes are the spec's own test IDs, used
only as references. No spec text, tables or figures are reproduced.

## Scope and actor

- **Actor under test: the PCD** (the contactless *terminal*). The test bench
  plays the card.
- **Bench:** a *Lower Tester* (LT) — a protocol contactless card simulator that
  acts as the reference PICC — plus an *Upper Tester* — a **Loop-Back
  application** running inside the terminal that turns each received R-APDU into
  the next C-APDU.
- **Purpose (narrow):** this suite does **not** test protocol conformance. It
  checks one capability only — that the terminal can **measure contactless
  timings accurately** and report them. Only **Type A** is defined in v1.0a.

## Test-ID scheme

`R-a..c.d` → here `PA001.xy`:
- `a` = frame type: **A** (Type A). (Type B parameter tables exist but no Type B
  test case is defined.)
- test type `0` = basic; test number `001`; optional subcase `xy`.
- `x` selects the reference exchange (three different applied delays); `y`
  selects the measurement kind.

## Test cases

| ID | Requirement (own words) | Spec area | Sim via signal_gen? |
|---|---|---|---|
| `PA001.x0` | For a Type A C-APDU/R-APDU exchange, the terminal measures the **Frame Delay Time (FDT)** — end of the command's last modulation to start of the response's first modulation — and reports a value whose error against the applied reference delay falls in the terminal's declared accuracy band. | Timing measurement accuracy — FDT | **partial** |
| `PA001.x1` | For the same exchange, the terminal measures **Time Taken** — start of the command to end of the response — and reports a value whose error against the reference falls in its accuracy band. | Timing measurement accuracy — Time Taken | **partial** |

Subcase `x` ∈ {0,1,2} applies three reference delays (roughly 2.43 ms, 7.43 ms,
17.43 ms), set through the ATS the LT returns. The reported error is graded into
accuracy bands (within ~0.10, 0.25, 0.50, 1.00 ms, or worse); tighter is better.
The terminal declares in its ICS whether it supports FDT and/or Time-Taken
measurement, which decides whether `y=0`/`y=1` runs.

## How the exchange runs (summary)

The LT drives a short Type A polling + activation (WUPA → ATQA → anticollision →
SELECT → RATS/ATS), the Loop-Back app selects the payment environment, then the
LT requests a measurement with a dedicated command; the terminal answers with
its measured value carried in a following command, and the scenario ends with an
End-Of-Test command. The applied reference delay lives in the ATS's frame-timing
field.

## Simulation feasibility

- **partial.** The signal generator + Verilated FPGA sniffer can reproduce the
  Type A activation and apply a **known** FDT on the card side (the LT role), and
  can **sniff** the frame in which the terminal reports its measured value, so the
  *applied-vs-reported* comparison is observable from a captured trace.
- What the signal generator **cannot** do: stand in for the PCD under test. The
  measurement itself is produced by a real terminal running the Loop-Back app, so
  a full run needs hardware. The generator validates the *bench* side only.

## Relationship to the other suites

- **vs PICC Digital:** inverted roles — here the terminal is the DUT and the
  bench is the reference PICC; in PICC Digital the card is the DUT and the bench
  is the reference PCD.
- **vs PCD Analogue:** that suite measures the terminal's RF waveform
  (field strength, modulation shape, timing at the analog layer); TMAE is a
  digital-layer timing-accuracy check of the terminal's own measurement function.
- This is the smallest of the suites: effectively one parameterised test case.
