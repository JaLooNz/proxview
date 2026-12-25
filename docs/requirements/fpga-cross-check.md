# Spy FPGA cross-check — what the conformance suite needs vs what the sniffer exposes

What I inspected (mainline HF FPGA in this tree): `fpga/common/hi_sniffer.v`, `fpga/pm5/fpga_pm5_hf.v`,
`fpga/common/min_max_tracker.v`. The combined A+B / field-aware sniffer lives on the sniff branches
(`pm5-sniff-*`), not in this working tree, so its details below are from this project's design notes, not
re-read here — flagged where that matters.

## What the sniffer FPGA outputs today

- **Mainline `hi_sniffer`** (mux3 = HF sniff) does **no demodulation**. It serialises the raw 8-bit ADC
  envelope sample out over SSP every sample; the ARM demodulates in software. So the ARM sees the full
  **amplitude envelope** — the raw material for modulation-depth and load-modulation-amplitude metrics —
  but at a high bandwidth, and it must demodulate Type A and Type B itself.
- **`min_max_tracker`** is an envelope follower (per-period min/max → slicing levels). It exists but is
  wired to the demod modes (`hi_iso14443a`, `hi_reader`), **not** to the sniff path.
- **Combined A+B sniffer** (this project, sniff branch): demodulates both types in the FPGA and emits
  **decoded frames with timestamps** (plus the `sniff_field` on/off + level-step side-channel I added).
  That moves work off the ARM and lets A and B be captured at once — but it emits **bits, not amplitude**,
  so the analog envelope is discarded in that path.

## Mapping to the test suite

| Test need | In a trace today? | FPGA change needed |
|---|---|---|
| Digital protocol (anticollision, activation, blocks) — ISO Annex G/H, EMVCo CA/CB/CC | **Yes** (combined sniffer frames) | none |
| Frame timing (FDT, FWT, SFGT, guard times) | **Yes** (32-bit carrier-period timestamps) | confirm frame-edge timestamp resolution is to the carrier period; adequate for µs budgets |
| CRC / parity / collision capture | **Yes** (frames carry CRC/parity state) | confirm colliding ATQA/ATQB are emitted as overlapping frames, not dropped |
| Field on/off, reset / power-off timing (CA233/CB233, EMV field) | **Partial** (`sniff_field` on/off + relative level steps) | none for timing; absolute field strength is not derivable (no calibration) |
| Modulation index / load-modulation amplitude (PCD Analogue TA12x/TB12x, TA13x) | **No** in the combined path (bits only) | **add an amplitude side-channel**: feed the sniff ADC through `min_max_tracker` and emit per-frame peak/trough (modulation depth) alongside the decoded frame |
| Carrier frequency 13.56 MHz ± tolerance (TAB112) | **No** | would need a frequency counter in the FPGA against a reference; not present — likely out of scope |
| Higher bit rates 212/424/848 (both types) | **Only on the HBR branch** | fold the higher-bit-rate decode paths (the `14ab-hbr` work) into the combined sniffer for conformance at those rates |
| Absolute RF quantities (field A/m, waveform edges, IQ) | **No** | not a sniffer capability — needs a calibrated analog bench; out of scope |

## Recommended FPGA changes, in priority order

1. **Amplitude side-channel (highest value).** Route the sniffer's ADC through `min_max_tracker` and emit,
   per captured frame, the modulation depth (peak vs trough) and a relative signal level. This turns the
   PCD-Analogue "partial" rows (modulation index trend, load-modulation amplitude sensitivity) and the
   decoder's modulation/Q-factor metrics into real, hardware-sourced data instead of estimates — without
   giving up the combined A+B demodulation. Cost: a small LUT budget for the tracker + a few bytes per
   frame in the trace format.
2. **Verify/raise timestamp resolution** at frame edges so FDT/SFGT/guard-time checks are exact; the trace
   format already carries 32-bit carrier-period timestamps, so this is a check, not necessarily a change.
3. **Collision emission** — make sure overlapping card responses in anticollision are logged as separate
   (bad-CRC) frames so the collision conformance cases are observable rather than dropped.
4. **Higher-bit-rate decode** in the combined sniffer, for conformance at 212/424/848 kbit/s.

## What stays out of scope (no FPGA change helps)

Absolute field strength, modulation-waveform shape (rise/fall/overshoot/undershoot), resonance, phase
stability and IQ demodulation — the PCD-Analogue §7.1 / ISO §7 methods — need a calibrated antenna,
oscilloscope and IQ equipment. A sniffer, however it is changed, measures a relative envelope, not a
calibrated RF quantity. These remain real-bench-only (the "N" rows in `coverage-comparison.md`).
