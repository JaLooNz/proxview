# Architecture and plan

One Kotlin code base. What the app knows and does is common code, the four systems only bring links, files and sharing.

```
 androidApp   iosApp   desktop (shared/jvmMain)
        \        |        /
         shared: user interface (Compose), AppState, Platform
                 links: BleProvider, WifiProvider  +  USB of Android and of Windows / Linux
                          |
         core: pure Kotlin, no dependency but coroutines
           transport  ->  device  ->  trace  ->  live   ->  rows, bars
                                        |->  apdu
                                        |->  timing
                                        |->  log       share
```

## The common API

All of it is in `core/src/commonMain`, a program without a user interface can use it as well.

| Layer | Interface | Does |
|---|---|---|
| Link | `LinkProvider`, `Transport` | finds devices, a stream of bytes over USB, BLE or Wi-Fi. The rest does not know which |
| Device | `SnifferClient`, `CaptureListener` | connects, starts, stops, counts lost frames and packets, watches the signal |
| Trace | `TraceParser`, `FrameDecoder`, `FrameReader`, `FrameSegments`, `ModulationRules`, `PhaseRules` | records to frames with type A / B / F, name, CRC, parity, what is in them, which bytes are framing and which payload, how it was modulated |
| APDU | `ApduAssembler`, `ApduDecoder`, `Command`, `Tlv`, `Kernels`, `TagNames`, `ValueBits` | blocks to APDUs, commands with class, P1 and P2 of ISO/IEC 7816-4, GlobalPlatform and EMV, status words, TLV, the values a card asks for in PDOL and CDOL, tags and bits by the EMV kernel that reads the application |
| Timing | `TimingRules`, `FieldRules`, `TimingWindow` | when a frame was allowed to start, for ISO/IEC 14443 and EMV |
| Live view | `CaptureModel`, `ApduTree`, `Timeline` | rows for lists, commands with their responses by card, bars for the timeline, what is visible, what was tapped |
| Replay | `Replay`, `ReplayStep`, `ReplayScript` | a capture to a self-contained replay script: how to bring the card up (UID, SAK, ATS or ATQB) and the APDU exchanges with their gaps |
| Logging | `CaptureStore`, `CaptureFile`, `Session`, `TransactionSplitter`, `Export` | the file that grows with the capture, sessions, CSV, text, JSON lines, replay script |
| Sharing | `Sharer`, `SharePage`, `QrCode` | AirDrop and others behind one interface, the page in the local network |

Rules for it:

- `core` has no code of a platform. A new system needs a `Platform`: links, a folder of the app and one that the user chooses, sharers.
- The file comes before the screen. What was shown is on the disk.
- One thread for the state. Links have their own threads and hand over through a channel.
- The results are those of the desktop client: the tests compare the frame list with its `trace export`.

## Bluetooth

The wireless module offers the service `AE86` with the characteristic `AE88` for both directions. It refuses pairing unless
`pm5 bwm ble pairing --on` was given, and it takes one connection; while there is one it is not to be found. So the app never pairs.

Android, iOS and Linux use the library Kable. On Windows that library ignores the reason when a connection fails, waits for ever when
Windows holds a connection already, and has room for 16 notifications only. There `native/windows-ble` does it, a small Rust program that uses
the interface of Windows and talks to the app over standard input and output.

## AirDrop

Apple gives nobody else an interface for it. So there are three ways behind `Sharer`:

| Where | How |
|---|---|
| iOS | the share sheet of the system |
| Android | Quick Share, which sends to AirDrop on the phones that Google lists for it. The receiver has to choose *Everyone for 10 minutes* |
| Windows, Linux, other Android phones | a page in the local network with a random address and a QR code |

The page has no encryption. Whoever is in the network and knows the address can read the files while the code is open.

## Sessions and folders

A `.pvsession` file is a line `ProxView session 1`, lines of `key=value`, an empty line and the trace as it is. Unknown keys are skipped.
`trace-bytes` is the length of the trace, a file that was cut short is not opened. Captures stay `.trace` files that the desktop client reads.

The device folder: a directory on Windows and Linux, the storage access framework on Android, a security-scoped bookmark on iOS. If it
cannot be written when a capture starts, the capture goes to the app folder and the log says so.

## Transactions

`TransactionSplitter` works on the time stamps of the device, live and on files alike. A transaction begins with the command that a card
answers first, polling before it is left out. It ends after a pause, 1 s if nothing else is chosen, or when the same polling command came
three times without an answer to anything. A reader that polls for other types in between, as EMV asks for, does not cut it.
The times in the files stay those of the whole recording.

## Time limits

`TimingRules` follows the session: FWT and SFGT from ATS or ATQB, S(WTX), the bit rates. A few windows of the standards depend on things that are not in a trace; they are not shown.

| Box | ISO/IEC 14443 | EMV |
|---|---|---|
| Card answers, type A | n = 9: 1172 or 1236 periods for ATQA, UID and SAK, later answers up to FWT | the same |
| Card answers, type B | 2304 periods at least, ATQB 7296 at most, then up to FWT | the same |
| Reader goes on | 1172 periods, type B: TR2, or SFGT | 6780 periods, or SFGT with its addition |
| Reader gives up | after FWT | after FWT + 49152 periods, 26.4 ms later at most |
| Next poll | type A 7000 periods from start to start | 5.1 ms without modulation, 3 ms after a type A poll without an answer |

## Next

1. A run of the app with a real Proxmark 5: each link, a long capture, a weak signal. The firmware's sniffer has had one, over USB and with
   the desktop client. Its watch of the reader's field missed most of the short pauses there, so the RF field of a live capture is not to be relied on yet.
   A change that is not in its `master` yet found all of them at a second reader, without a card.
2. The numbers of an APDU next to its bar, measuring between two points of the timeline.
3. JSON lines over TCP while a capture runs, for other programs.
4. Older firmware without live frames: fetch the trace at the end.
