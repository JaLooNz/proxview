# Features

ProxView shows what a Proxmark 5 hears on the HF side: the frames of a reader and a card, the APDUs they carry, and the timing
against ISO/IEC 14443 and EMV — live, on Windows, Linux, Android and iOS. It only listens.

## Capture

- **Live view**: frames arrive as the reader and card speak, over USB, Bluetooth LE or Wi-Fi. A Proxmark 3 on current firmware
  works in a basic way over USB (one type at a time, frames after *Stop*).
- **Recording**: by button or by itself on connect, reconnecting when the link breaks; the start time is in the file name.
- **Transactions**: besides the whole recording, a file per card, cut when the card leaves or after a pause you choose.
- **Sessions**: a capture with a note, the log and your place, in one `.pvsession` that reopens on any of the four systems.
- **Battery and RF field**: the device battery between captures; when the reader's field comes and goes (with the field-watch
  firmware), including the off and first-command times against ISO/IEC 14443 and EMV. On a Proxmark 5 the firmware still misses most
  short pauses of a polling reader.

## Frames

- **Type and modulation**: every frame marked A, B or FeliCa, with the coding and bit rate it implies (not measured); rate
  changes stand out.
- **Decode**: ATQA, SAK, ATS, ATQB (standard and extended) and the rest in words; CRC and type A parity checked; polling with
  no answer folded to one line; filter by bytes, name, type or side.
- **Bytes**: framing in grey, payload on a light ground; in APDUs a colour each for CLA, INS, P1, P2, Lc, data, Le and the
  status word.

## APDUs and transactions

- **APDUs**: reassembled from the blocks, chaining joined, with TLV objects and status words; card numbers and PINs masked
  unless you ask. A small timeline above the list links to the APDU you tap and back.
- **Tree**: cards, their commands and under each command its response; a tap goes to it in the list and the timeline. An open
  command leads to its response and back. Next to the list on a wide screen, in its place on a phone.
- **Commands**: P1/P2 and class in words for ISO/IEC 7816-4, GlobalPlatform (with secure channels) and EMV (contact, and
  the contactless kernels 2 to 8 with their data storage; tested with one real payment only, a public sample of the
  Proxmark3 project).
  PDOL, CDOL and DSDOL requests and log entries get their names.
- **Values**: dates, amounts, currencies, AIP, AFL, TVR, verification methods, action codes, terminal capabilities, qualifiers,
  biometry and more of EMV in words. Where kernels give a tag different meanings, the one that reads the application counts.
- **Cards**: a line per card with its number, applications, decision, time and errors; a tap jumps to its part of the capture.

## Timeline

- A bar for each frame and APDU, reader above and card below, with boxes for when the next frame was allowed to start. Tap a
  bar to jump; drag to move (hold first for a tenth of the speed); zoom with two fingers or the wheel; drag the strip to go
  anywhere. Elapsed and gap times between the lanes.

## Files and sharing

- Each capture is written to a `.trace` file as it comes; the desktop client reads it with `trace load`.
- Export as a frame list (CSV), text, or one JSON object per line.
- Share by AirDrop / Quick Share where it reaches, the share sheet, or a QR-code page on your local network.
- Captures and sessions go to the app folder or one you choose (an SD card on Android).
