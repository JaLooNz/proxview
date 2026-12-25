# ProxView

Live HF captures of a Proxmark 5 on Windows, Linux, Android and iOS: what reader and card say while they say it, with APDUs, a
timeline against the time limits of ISO/IEC 14443 and EMV, and export.

It only listens. The device needs a firmware with the combined ISO/IEC 14443 A, B and FeliCa sniffer that sends live frames, branch
[`pm5-sniff-live-field`](https://github.com/JaLooNz/proxmark3/tree/pm5-sniff-live-field). `pm5-sniff-live-wireless` works too, without the RF field.

A Proxmark 3 with a current firmware works in a basic way, over USB: one type at a time (A, B or FeliCa), and the frames show up after *Stop*, as many as
fit in its memory. There is no live view, RF field, battery or higher bit rate. The times of its type B captures are estimates, so they have no limits.

**State: tested with simulated devices and signals, and with recordings of real cards from older hardware. Not with a real Proxmark 5 yet.**

| | USB | Bluetooth LE | Wi-Fi | Share |
|---|---|---|---|---|
| Windows 10 or later | yes | yes | yes | QR code, save |
| Linux | yes | yes, experimental library | yes | QR code, save |
| Android 8 or later | yes, with an OTG cable | yes | yes | AirDrop on phones with a Quick Share that supports it, other apps, QR code |
| iOS 15 or later | not possible, iOS gives apps no USB serial devices | yes | yes | AirDrop, share sheet |

| Frames | APDUs with their timeline | Timeline with limits, elapsed and gap times |
|---|---|---|
| ![Frames](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-frame.png) | ![APDUs with their timeline](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-command.png) | ![Timeline with limits, elapsed and gap times](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-timeline-near.png) |

- **Type and modulation**: every frame is marked A, B or FeliCa ("type C"), with ASK 100% or 10%, OOK, BPSK, the coding and the bit rate. They follow from the type and the agreed bit rate, they are not measured. Changes of the bit rate stand out in the list and on the timeline.
- **RF field**: when the reader's field comes and goes, and its steps on the timeline, without a scale. The times it was off, and on before the first command, against ISO/IEC 14443 and EMV. Needs the firmware of the branch `pm5-sniff-live-field`.
- **Battery**: its level and whether it charges, between captures.
- **Phases**: activation and the active protocol of part 4 on light grounds.
- **Values**: dates, amounts, currencies, AIP, AFL, TVR, verification methods, terminal and card qualifiers of EMV in words.
- **Cards**: a line for each card with its number, applications, decision, time and errors. A tap goes to its part of the capture.
- **Commands**: P1, P2 and the class in words for ISO/IEC 7816-4, GlobalPlatform with its secure channels, and EMV with kernels 2 and 3. Of kernel 8, READ DATA and WRITE DATA are a guess and say so. The values that a card asks for in PDOL and CDOL get their names.
- **Bytes**: framing in grey, payload on a light ground, in APDUs a colour each for CLA, INS, P1, P2, Lc, data, Le and the status word.
- **Times**: how long each frame and APDU took and the gap before it, in the lists and between the lanes of the timeline.
- **Frames**: type, name with the command in a block, what is in ATQA, SAK, ATS, ATQB and others, CRC, parity, times. Polling without an answer is counted in one line. Filter by bytes, name, type or side.
- **APDUs**: out of the blocks, chained ones put together, with TLV objects and status words. Card numbers and PINs are masked unless you ask for them.
  A small timeline above the list goes to the APDU that you tap, and the list to the bar that you tap.
- **Timeline**: a bar for each frame and each APDU, reader above, card below. Boxes show when the next frame was allowed to start. Tap
  a bar to go to it. Drag to move, hold first to move at a tenth of the speed, zoom with two fingers or the wheel, drag
  the strip below to go anywhere in the capture.
- **Tests**: the digital conformance tests of ISO/IEC 10373-6 and the EMVCo Contactless Level 1 test plan, run over the open
  capture: checksum, parity, anticollision, activation, the block protocol and the frame waiting and guard times. A sniffer
  only listens, so a test that needs a chosen frame sent (a wrong CRC, a frame too early) is marked as needing an active test.
- **Files**: each capture is written to a `.trace` file as it comes. The desktop client reads it with `trace load`. Export as frame
  list (CSV), text or a JSON object a line.
- **Recording**: by button, or by itself as soon as the device is connected; it then connects again when the link breaks. The start time is in the
  name, `hf-20261224-120000.trace`.
- **Transactions**: a file for each card besides the whole recording, `hf-20261224-120000-001-120342.trace`, cut when the card is gone or after a
  pause that you choose. *Cut* does it afterwards.
- **Sessions**: save a capture with a note, the log and the place where you are, `.pvsession`. Opening it brings all of that back, on
  any of the four systems.
- **Folder**: captures and sessions go to the folder of the app or to one of the device that you choose, on Android an SD card as well.
- **QR code**: a page in your local network for phones that AirDrop does not reach, there until you close the code.

## Get it

[Releases](https://github.com/JaLooNz/proxview/releases) and, for each commit, the artifacts of the
[builds](https://github.com/JaLooNz/proxview/actions). The iOS file is not signed: a tool like AltStore or Sideloadly signs it with your Apple ID,
or build it with Xcode. On Linux your user has to be in the group `dialout` for USB.

**Bluetooth:** search in the app. *Add device* in the settings of Windows, Android or iOS fails, the module takes no pairing by default. If you
switched pairing on with `pm5 bwm ble pairing --on`, the system asks for the passkey.

- Guides with pictures: [Windows](docs/guide/WINDOWS.md), [Linux](docs/guide/LINUX.md), [Android](docs/guide/ANDROID.md), [iPhone and iPad](docs/guide/IOS.md)
- [How it is put together, and what comes next](docs/ARCHITECTURE.md)
- [Building it](docs/BUILDING.md)

Listen only to cards and readers that are yours or that you may test. Captures hold everything that was sent, card numbers as well.

GPL-3.0-or-later, see [LICENSE.txt](LICENSE.txt). Formats and rules come from the Proxmark3 project.
