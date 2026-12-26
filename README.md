# ProxView

Live HF captures of a Proxmark 5 on Windows, Linux, Android and iOS: what the reader and card say while they say it, with APDUs, a
timeline against the time limits of ISO/IEC 14443 and EMV, a digital conformance suite, and export. It only listens.

**[Features](FEATURES.md)** · **[Screenshots](#screenshots)** · **[User guides](#user-guides)** · **[Conformance tests](#conformance-tests)** · **[Install](#install)** · **[Build](docs/BUILDING.md)** · **[Architecture](docs/ARCHITECTURE.md)**

> **State:** tested with simulated devices and signals, and with recordings of real cards from older hardware. Not with a real
> Proxmark 5 yet.

## Contents

- [What it is](#what-it-is)
- [Platforms](#platforms)
- [Screenshots](#screenshots)
- [Features](#features)
- [Conformance tests](#conformance-tests)
- [Install](#install)
- [User guides](#user-guides)
- [Project docs](#project-docs)

## What it is

ProxView shows an HF capture as it arrives: every frame marked A, B or FeliCa with its coding and bit rate, the APDUs reassembled
from the blocks, a timeline against the ISO/IEC 14443 and EMV time limits, the reader's RF field and the device battery, and a
Tests tab that grades the capture against ISO/IEC 10373-6, EMVCo Contactless L1 and FeliCa.

It only listens. The device needs a firmware with the combined ISO/IEC 14443 A, B and FeliCa sniffer that sends live frames, branch
[`pm5-sniff-live-field`](https://github.com/JaLooNz/proxmark3/tree/pm5-sniff-live-field) (`pm5-sniff-live-wireless` works too,
without the RF field). A Proxmark 3 on current firmware works in a basic way over USB: one type at a time, frames after *Stop*,
no live view, RF field, battery or higher bit rate.

## Platforms

| | USB | Bluetooth LE | Wi-Fi | Share |
|---|---|---|---|---|
| Windows 10 or later | yes | yes | yes | QR code, save |
| Linux | yes | yes, experimental library | yes | QR code, save |
| Android 8 or later | yes, with an OTG cable | yes | yes | AirDrop on phones with a Quick Share that supports it, other apps, QR code |
| iOS 15 or later | not possible, iOS gives apps no USB serial devices | yes | yes | AirDrop, share sheet |

## Screenshots

| Frames | APDUs with their timeline | Timeline with limits, elapsed and gap times |
|---|---|---|
| ![Frames](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-frame.png) | ![APDUs with their timeline](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-command.png) | ![Timeline with limits, elapsed and gap times](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-timeline-near.png) |

Card detection, a full EMV transaction, anticollision of several cards, and the conformance tests:

| Card detection and activation | EMV transaction | Anticollision of several cards |
|---|---|---|
| ![Card detection and activation](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/capture-detection.png) | ![EMV transaction](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/emv-transaction.png) | ![Anticollision of several cards](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/anticollision.png) |

| ISO/IEC 10373-6 tests | EMVCo Level 1 tests | Collision handling graded |
|---|---|---|
| ![ISO/IEC 10373-6 tests](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/tests-iso.png) | ![EMVCo Level 1 tests](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/tests-emv.png) | ![Collision handling graded](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/tests-collision.png) |

More pictures per platform are in the [user guides](#user-guides).

## Features

The short version: every frame typed and decoded, APDUs with TLV and status words, a timeline against the spec time limits, the
RF field and battery, cards and their transactions, sessions and files, and a conformance Tests tab. The **full list, grouped, is
in [FEATURES.md](FEATURES.md)**. Highlights:

- **Frames & modulation** — A / B / FeliCa, coding and bit rate (implied, not measured), rate changes flagged; ATQA, SAK, ATS,
  (extended) ATQB and the rest decoded; CRC and parity checked; filter by bytes, name, type or side.
- **APDUs & transactions** — reassembled from the blocks, chaining joined, TLV and status words; ISO 7816-4, GlobalPlatform and EMV
  (kernels 2 to 8) commands in words; card numbers and PINs masked by default; a card list with decisions.
- **Timeline** — a bar per frame and APDU, reader above and card below, with the next-frame-allowed windows; pan and zoom.
- **RF field & battery** — field on/off and its timing against ISO/IEC 14443 and EMV; device battery between captures.
- **Tests** — the digital conformance suite; see below.
- **Files & sharing** — `.trace` files, per-card transaction files, `.pvsession`, CSV/text/JSON export, AirDrop/Quick Share/QR.

## Conformance tests

A separate **Tests** tab grades the open capture against ISO/IEC 10373-6, the EMVCo Contactless Level 1 test plan, FeliCa
(JIS X 6319-4), and a group of beyond-spec exception checks — shown as sections, each with a pass / fail / not-seen / active-test
summary. Coverage includes bit coding and framing, anticollision and initialization (multi-card collisions, the extended ATQB),
the half-duplex block protocol, frame waiting and guard times, polling, activation, the EMV transaction, the reader (PCD) side,
the FeliCa commands, and malformed / out-of-sequence stimuli. Cases are titled in our own words with the official clause and
test-case references, since the procedures are copyrighted.

- What each case checks, and how it maps to the specs: [docs/requirements](docs/requirements/README.md)
- Reader tests with a faulty card, beyond the specs: [docs/requirements/beyond-spec-pcd.md](docs/requirements/beyond-spec-pcd.md)
- Coverage comparison across specs: [docs/requirements/coverage-comparison.md](docs/requirements/coverage-comparison.md)

## Install

[Releases](https://github.com/JaLooNz/proxview/releases) and, for each commit, the artifacts of the
[builds](https://github.com/JaLooNz/proxview/actions). The iOS file is not signed: a tool like AltStore or Sideloadly signs it with
your Apple ID, or build it with Xcode. On Linux your user has to be in the group `dialout` for USB.

**Bluetooth:** search in the app. *Add device* in the settings of Windows, Android or iOS fails — the module takes no pairing by
default. If you switched pairing on with `pm5 bwm ble pairing --on`, the system asks for the passkey.

## User guides

Step-by-step, with pictures, per platform:

- [Windows](docs/guide/WINDOWS.md)
- [Linux](docs/guide/LINUX.md)
- [Android](docs/guide/ANDROID.md)
- [iPhone and iPad](docs/guide/IOS.md)

## Project docs

- [Features, in full](FEATURES.md)
- [How it is put together, and what comes next](docs/ARCHITECTURE.md)
- [Building it](docs/BUILDING.md)
- [Conformance requirements and spec mapping](docs/requirements/README.md)

---

Listen only to cards and readers that are yours or that you may test. Captures hold everything that was sent, card numbers as well.

GPL-3.0-or-later, see [LICENSE.txt](LICENSE.txt). Formats and rules come from the Proxmark3 project.
