# Features

ProxView shows what a Proxmark 5 hears on the HF side: the frames of a reader and a card, the APDUs they carry, the timing
against ISO/IEC 14443 and EMV, and a digital conformance suite — live, on Windows, Linux, Android and iOS. It only listens.

## Capture

- **Live view**: frames arrive as the reader and card speak, over USB, Bluetooth LE or Wi-Fi. A Proxmark 3 on current firmware
  works in a basic way over USB (one type at a time, frames after *Stop*).
- **Recording**: by button or by itself on connect, reconnecting when the link breaks; the start time is in the file name.
- **Transactions**: besides the whole recording, a file per card, cut when the card leaves or after a pause you choose.
- **Sessions**: a capture with a note, the log and your place, in one `.pvsession` that reopens on any of the four systems.
- **Battery and RF field**: the device battery between captures; when the reader's field comes and goes (with the field-watch
  firmware), including the off and first-command times against ISO/IEC 14443 and EMV.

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
- **Commands**: P1/P2 and class in words for ISO/IEC 7816-4, GlobalPlatform (with secure channels) and EMV (contact, and
  the contactless kernels 2 to 8 with their data storage). PDOL, CDOL and DSDOL requests and log entries get their names.
- **Values**: dates, amounts, currencies, AIP, AFL, TVR, verification methods, action codes, terminal capabilities, qualifiers,
  biometry and more of EMV in words. Where kernels give a tag different meanings, the one that reads the application counts.
- **Cards**: a line per card with its number, applications, decision, time and errors; a tap jumps to its part of the capture.

## Timeline

- A bar for each frame and APDU, reader above and card below, with boxes for when the next frame was allowed to start. Tap a
  bar to jump; drag to move (hold first for a tenth of the speed); zoom with two fingers or the wheel; drag the strip to go
  anywhere. Elapsed and gap times between the lanes.

## Tests — digital conformance

A separate Tests tab runs a digital conformance suite over the open capture: the ISO/IEC 10373-6 methods and the EMVCo
Contactless Level 1 test plan, a FeliCa (NFC-F) group and a beyond-spec exception group, 114 cases shown as sections
(ISO/IEC 10373-6, EMVCo, FeliCa and Exception handling), each with a pass / fail / not-seen / active-test summary. Cases are titled in our own words with the official clause and test-case references, because the
procedures themselves are copyrighted.

Groups:

- **Bit coding and framing** — CRC_A / CRC_B, type A parity, the 7-bit short frame, frame size against the announced FSD / FSC,
  and the reaction to a frame with a wrong CRC or parity.
- **Anticollision and initialization** — ATQA and its UID-size field, the BCC of the anticollision answer, the SEL / NVB coding,
  the cascade tag and UID size over one, two or three levels, the SAK and its ISO/IEC 14443-4 bit; the type B ATQB and ATTRIB,
  the **extended ATQB** (SFGI); RATS and the ATS fields (TL, T0, FSCI, FWI, TC); PPS.
- **Bit collisions** — two or more cards answering at once. The reader resolves them by repeating the anticollision with a
  rising NVB (it fixes the UID bits up to the collision, selecting higher bits, until a full SELECT), one card at a time.
  Graded for type A at the ATQA, the UID answer and the ATS, and for type B at the ATQB, with and without time slots.
- **Half-duplex block protocol** — the PCB of every I / R / S block, block-number toggling, CID, NAD, chaining both ways, the
  S(WTX) range and grant, and DESELECT.
- **Frame waiting and guard times** — the card's frame delay and frame waiting time, the reader's start-up guard time and its
  honouring of a waiting-time extension.
- **EMV Contactless Level 1** — polling order and guard time, activation into part 4 at the default rate, the FWI / SFGI codes,
  the transaction (PPSE, AID, GPO, the cryptogram decision), field reset / power-off / first-command times, RF reset and
  removal.
- **Reader (PCD) side** — the reader's own parity, running the anticollision loop to a full SELECT, granting the card's WTX, and
  recovering with R(NAK).
- **Reader with a faulty card** — beyond the specifications: how the reader takes a wrong UID, SAK, ATS or ATQB, blocks that are
  too long, damaged, reserved or out of turn, and endless chains, and whether it hangs or sends damaged frames afterwards. Listed
  only if the capture has such an answer. See [docs/requirements/beyond-spec-pcd.md](docs/requirements/beyond-spec-pcd.md).
- **FeliCa (NFC-F, JIS X 6319-4)** — the length byte and CRC-16 of each frame, the Polling command and its response (IDm and PMm),
  matching command and response codes, a consistent card number (IDm) across a session, and a structured transaction
  (Request Service, Read and Write Without Encryption with their status flags).

A sniffer only listens, so a case stays *active* until the capture contains the stimulus it checks. Most cases can be driven end
to end from a **simulated signal path** — the analog signal generator and the Verilated FPGA sniffer in the firmware tree — so a
run produces card detection, anticollision of several cards, collisions, a full EMV transaction and the field events. The one
case that cannot be driven that way is the card *enforcing* the minimum frame delay, which needs an instrument that polls below
the limit and checks the card stays silent. The app's decoder is checked frame-for-frame against the firmware's C decoder over
that signal path.

See [docs/requirements](docs/requirements/README.md) for how the cases map to the specifications.

## Files and sharing

- Each capture is written to a `.trace` file as it comes; the desktop client reads it with `trace load`.
- Export as a frame list (CSV), text, or one JSON object per line.
- Share by AirDrop / Quick Share where it reaches, the share sheet, or a QR-code page on your local network.
- Captures and sessions go to the app folder or one you choose (an SD card on Android).
