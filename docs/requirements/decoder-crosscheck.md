# Decoder cross-check — app vs firmware, over the FPGA sim

The ProxView Kotlin frame decoder and the firmware's C decoder must read the same bits. This check drives
both from the same source: the Verilated FPGA sniffer (`fpga_pm5_hf`) decodes a signal the analog
generator produced, prints the firmware C decoder's frames to stdout, and writes the same session to
`sim.trace`; the app decoder then reads `sim.trace` and the two frame lists are diffed.

`tools/pm5_sniff_sim/decoder_crosscheck.sh` runs the matrix: 3 plans (session_c, at_limits, refuse) ×
4 seeds × 3 analog conditions (nominal; 100 ppm / level 70 / noise 10; 300 ppm / level 50 / noise 5).

## Result

**36 / 36 exact frame-for-frame matches**, including at the harshest analog condition.

Getting there found one real decoder bug: the app reset the type to A on *any* one-byte frame, so a
one-byte noise byte between a Type B session and a Type A poll was mislabelled; the firmware only switches
on an actual REQA/WUPA. Fixed in `FrameDecoder` (a one-byte noise frame now keeps the current type). The
other apparent difference was not a decoder issue — `CaptureModel` collapses repeated polls into one
summary row, so the raw `FrameDecoder` output is the right thing to compare, and it matches exactly.

## Why it matters

The conformance verdicts are only as trustworthy as the frames they read. This ties the app decoder to the
firmware decoder through the real FPGA logic, under a sweep of carrier offset, modulation level and noise —
so a trace that passes the Tests tab was decoded the same way the Proxmark firmware would.
