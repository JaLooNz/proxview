# ProxView on Android

The pictures come from the tests of the app: the real screens, with a made-up card and a stand-in for the links of Android.

## Install

From [Releases](https://github.com/JaLooNz/proxview/releases), or from a [build](https://github.com/JaLooNz/proxview/actions) while you are signed in to GitHub: `ProxView-android.apk`. Open it on the phone and allow the installation from this source. Android 8 or later.

Without a signing key of the repository every build has another one: remove the old app before you install a new one, and share or move its captures first.

## Connect

**USB:** an OTG cable, the app asks for permission. **Bluetooth:** press *Search* in the app and choose the Proxmark 5. Do not add it in the settings of Android: the module takes no pairing unless you switched that on, and only one connection at a time.

**Wi-Fi:** switch it on once with the Proxmark client, `pm5 bwm wifi on --ssid <name> --pwd <password>`, and type the address that it tells.

| The start screen |
|---|
| ![The start screen](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-connect.png) |

The Proxmark 5 needs a firmware with the live sniffer, see the [README](../../README.md). Close the Proxmark client first, and hold the antenna between
reader and card. Then **Start**, or tick *Start by itself when connected* before.

With a battery module the level of its battery stands under the name of the device. It is read every 30 seconds, but not during a capture, which any
command would end.

**Proxmark 3:** plug it in over USB, with a current firmware. Choose type A, type B or FeliCa before *Start*. The frames show up after *Stop*: there is no live view
and no RF field. It ends by itself when its memory is full. The times of type B are estimates, the limits are left out there.

| Choose the type | While it listens | After Stop |
|---|---|---|
| ![Choose the type](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/older-ready.png) | ![While it listens](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/older-capture.png) | ![After Stop](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/older-frames.png) |

## Frames

Each line is a frame: who sent it, its type (A, B or FeliCa, also called type C), its name, when. Below it the gap before it, how long it took, and its
modulation, which follows from the type and the agreed bit rate and is not measured. The buttons above the list
filter it: a phase, a side, a type, what is outside the limits, changes of the bit rate (marked like `106k → 424k`) or the RF field. Bytes of the framing are grey, the payload has a light
ground, and an APDU in it a colour for each part. Tap a frame for what it says, its parts, and the time limits of ISO/IEC 14443 and EMV.

| Frames | Tap the ATS: what the card can do | Tap a block: the command in it |
|---|---|---|
| ![Frames](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-frames.png) | ![Tap the ATS: what the card can do](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-frame.png) | ![Tap a block: the command in it](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-block.png) |

| A change of the bit rate in the list | The same on the timeline |
|---|---|
| ![A change of the bit rate in the list](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/rate-frames.png) | ![The same on the timeline](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/rate-timeline.png) |

The light grounds: yellow while a card is activated, blue while the protocol of ISO/IEC 14443-4 is active. The timeline has them too.

![Activation and protocol](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/phases-frames.png)

## Cards

A line for each card that was at the reader: its number, the applications that were chosen, what an EMV card decided, how long it took and what went wrong.
Tap it for its part of the timeline, or go to its frames or APDUs. A reader that looks for the same card again within a second gets no new line.

![Cards](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/cards.png)

## APDUs

Blocks put together to commands and responses. The small timeline goes to the one that you tap. Bit fields of EMV like TVR, AIP or the list of verification methods are spelled out. With more
than ten APDUs there is a search. Card numbers and PINs are masked unless you tick *Card numbers, PINs*.
The raw bytes under Frames and in shared files always have them.

| APDUs | Tap a command: CLA, INS, P1, P2, Lc, data, Le | Tap a response: its data, the status |
|---|---|---|
| ![APDUs](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-apdus.png) | ![Tap a command: CLA, INS, P1, P2, Lc, data, Le](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-command.png) | ![Tap a response: its data, the status](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-response.png) |

## Timeline

Drag to move, pinch to zoom. Press and hold first, then it moves at a tenth of the speed.
The upper edge of a bar has the colour of its type, a line with both rates shows a change of the bit rate. The strip below is the whole capture. The lane in the middle has the elapsed times on blue and green and the gaps between them. The thin boxes show when a frame was
allowed to start, ISO/IEC 14443 above the bars and EMV below, red where it came outside. Tap a bar to go to it.

| The whole capture | Nearer | Tap a bar: its APDU |
|---|---|---|
| ![The whole capture](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-timeline.png) | ![Nearer](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-timeline-near.png) | ![Tap a bar: its APDU](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-bar.png) |

| Show frames: the blocks it came in |
|---|
| ![Show frames: the blocks it came in](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-show-frames.png) |

**RF field:** with the firmware `fullimage-live-field.elf` the lane at the bottom shows the steps of the reader's field and where it was off. The heights compare
within a capture only: they change with the place of the antenna and are no field strength. The list has a
line when it comes or goes; between polling commands without an answer that is only counted. A `.trace` file has no place for it, the app keeps it in a `.field` file next to it. To send both, share or save a session.

| The field in the list, button *RF field* | On the timeline | Off times against the limits |
|---|---|---|
| ![The field in the list](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/field-frames.png) | ![On the timeline](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/field-timeline.png) | ![Off times against the limits](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/field-limits.png) |

Each time off is held against the limits: ISO/IEC 14443 5 ms or more, EMV 5.1 to 10 ms for a reset, 15 ms or more for a power-off. The first command
after the field came has them too: 5 ms or more, for EMV 5.1 to 10 ms. Red is outside.

## Tests

The **Tests** tab runs the digital conformance suite over the open capture: the ISO/IEC 10373-6 methods and the EMVCo
Contactless Level 1 test plan, as two sections each with a pass / fail / not-seen / active-test summary. A green dot passes, a
red one fails, grey was not seen in this capture, and a hollow one needs a driven stimulus. Each row carries the official clause
and test-case reference, and a tag for the card (PICC), the reader (PCD) or both.

| ISO/IEC 10373-6 | EMVCo Level 1 | Collision handling |
|---|---|---|
| ![ISO/IEC 10373-6 tests](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/tests-iso.png) | ![EMVCo Level 1 tests](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/tests-emv.png) | ![Collision handling graded](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/tests-collision.png) |

Card detection and activation, anticollision of one or more cards, and a full EMV transaction show in the frame and APDU lists:

| Detection and activation | Anticollision of several cards | EMV transaction |
|---|---|---|
| ![Card detection and activation](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/capture-detection.png) | ![Anticollision of several cards](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/anticollision.png) | ![EMV transaction](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/emv-transaction.png) |

## Files and sharing

Captures go to the folder of the app, or to one that you choose, on an SD card as well.

**AirDrop, Quick Share** reaches iPhones, iPads and Macs from phones whose Quick Share supports that; the other side sets AirDrop to *Everyone for 10 minutes*. **QR code** works with any phone in the same Wi-Fi. **Another app** opens the share sheet.

| Files | Tap Share | Tap Save session |
|---|---|---|
| ![Files](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-files.png) | ![Tap Share](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-share.png) | ![Tap Save session](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-tap-save-session.png) |

| Log |
|---|
| ![Log](https://raw.githubusercontent.com/JaLooNz/proxview/screenshots/android-log.png) |

A capture goes on with the screen off, a notification shows it. Some phones end apps in the background to save power; take ProxView out of that in the settings of the battery.
