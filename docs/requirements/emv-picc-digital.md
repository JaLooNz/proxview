# PICC Digital — requirements (EMVCo Contactless L1, PICC Digital Test Cases v3.2b.r)

**Actor under test: PICC (the card).** The test bench acts as a reference PCD (the "Lower Tester", LT) that drives the exchange; the card's answers and their timing are judged.

These are my own-words summaries of each official test-case family, with the official EMVCo ID as a bare reference. The spec's procedures, tables and figures are **not** reproduced. Governing specs: EMV CL L1 (Contactless Interface Spec), ISO/IEC 14443‑2/‑3/‑4, ISO/IEC 10373‑6.

Framework facts used below (from the spec's generic section): the LT applies the default EMV CL timings; it initiates by raising the field for ≥ tP (to reach IDLE); it waits ≥ 100 ms before declaring a time-out; for Type A it checks SoF, parity and the two CRC bytes of every card frame, for Type B SoS/EoS, the start bit (0) + 8 data bits + stop bit (1) and the two CRC bytes. Timing is measured end-of-one-sequence to start-of-next. Key constants referenced: SFGT = 1179648/fc, FDT_PCD = 8184/fc (default), EGT_PCD = 384/fc, SoS = 1344/fc low then 320/fc high, EoS = 1344/fc low then transition.

**"Sim via signal_gen"** = can the FPGA/analog signal-generator harness model this case? The generator produces a scripted reader↔card exchange with controllable carrier offset (ppm), modulation level, noise and injected frame errors, which the Verilated sniffer decodes. It validates the **test logic and the sniffer/decoder**, not a physical card. So "yes" means the case is reproducible as a modelled exchange; "partial" means it needs field-drop/reset modelling or a behaviour the current plans don't script yet.

## State machines (what the error-state families walk)

These are the ISO/IEC 14443-3/-4 state machines the card moves through; the error-injection families
(CA2xx / CB2xx / CC2xx) inject a bad or out-of-sequence frame in each named state and check the card
reacts correctly. Drawn in our own notation, not copied from the spec.

<a id="sm-a"></a>
### Type A card — ISO/IEC 14443-3 (CA families)

```mermaid
stateDiagram-v2
    [*] --> IDLE: field on, tP
    IDLE --> READY: REQA / WUPA
    READY --> READY1: SELECT CL1, cascade tag (7B/10B UID)
    READY1 --> READY2: SELECT CL2, cascade tag (10B UID)
    READY --> ACTIVE: SELECT CL1 completes (4B UID, SAK)
    READY1 --> ACTIVE: SELECT CL2 completes (7B UID, SAK)
    READY2 --> ACTIVE: SELECT CL3 completes (10B UID, SAK)
    ACTIVE --> PROTOCOL: RATS / ATS
    PROTOCOL --> HALT: S(DESELECT)
    ACTIVE --> HALT: HLTA
    HALT --> READY: WUPA
    IDLE --> [*]: field off, power-off
    note right of IDLE: error here = CA204
    note right of READY: error = CA206 / READY' CA207 / READY'' CA208
    note right of ACTIVE: error = CA216 / CA217 / CA218
    note right of HALT: error from ACTIVE = CA226-228, from PROTOCOL = CA230-232
```

<a id="sm-b"></a>
### Type B card — ISO/IEC 14443-3 (CB families)

```mermaid
stateDiagram-v2
    [*] --> IDLE: field on, tP
    IDLE --> READY_REQUESTED: REQB / WUPB
    READY_REQUESTED --> READY_DECLARED: ATQB (slot won)
    READY_DECLARED --> ACTIVE: ATTRIB
    ACTIVE --> HALT: HLTB / S(DESELECT)
    HALT --> READY_REQUESTED: WUPB
    IDLE --> IDLE: WUPA ignored (CB228 cross-tech)
    note right of IDLE: error here = CB204
    note right of READY_REQUESTED: error in READY = CB206
    note right of HALT: error from READY = CB226, from ACTIVE = CB227
```

<a id="sm-block"></a>
### Block protocol — ISO/IEC 14443-4 (CC families)

```mermaid
stateDiagram-v2
    [*] --> Activated: ATS / ATTRIB response
    Activated --> Exchange: (optional PPS)
    Exchange --> Exchange: I-block <-> I-block, block number toggles (CC001)
    Exchange --> ChainIn: reader chains I-blocks, M=1 (CC110)
    ChainIn --> Exchange: card R(ACK)
    Exchange --> ChainOut: card chains its answer (CC120)
    ChainOut --> Exchange: reader R(ACK)
    Exchange --> WaitExt: card S(WTX) request / reader grant (CC207)
    WaitExt --> Exchange
    Exchange --> Presence: R(NAK) / empty I-block presence check (CC101/CC102)
    Presence --> Exchange
    Exchange --> Deselected: S(DESELECT)
    Deselected --> [*]
    note right of Exchange: error in a block = CC203 / CC206 / CC210 / CC245
```

<a id="sm-emv-poll"></a>
### EMV contactless polling and activation (CC001 / EMV CL Book D)

```mermaid
stateDiagram-v2
    [*] --> FieldOff
    FieldOff --> PollA: field on, WUPA
    PollA --> ActivateA: ATQA, anticollision, SELECT, RATS
    PollA --> PollB: no type A, WUPB
    PollB --> ActivateB: ATQB, ATTRIB
    PollB --> FieldOff: no card, power-off then retry
    ActivateA --> Transaction: PPSE, GPO, read records, GENERATE AC
    ActivateB --> Transaction
    Transaction --> Removal: card gone, field off / poll resumes
    Removal --> [*]
```

## Type A — card tests (CAxxx)

> State machine: [Type A card states](#sm-a) — the error-state families (CA204–CA232) inject a fault in each state.


| ID | Requirement (own words) | Spec area | Sim via signal_gen? |
|---|---|---|---|
| CA001 / CA002 / CA003 | Basic Type A activation and a measured exchange for a 4/7/10-byte UID: the card answers REQA/WUPA, runs anticollision for every cascade level, replies to SELECT and RATS, and its frame-delay and waiting times fall in the allowed windows. | 14443‑3/‑4 activation + timing | yes |
| CA010.XY / CA011.XY / CA012.XY | Same basic exchange but the reader uses the minimum and then longer frame-delay times toward the card (PCD→PICC), for 4/7/10-byte UID; the card must still answer correctly at each delay. | 14443‑3 FDT (reader side) | yes (ppm/timing + modelled frames) |
| CA116 / CA117 / CA118 | The card follows the Type A anticollision state machine correctly through a full, clean selection for a 4/7/10-byte UID (idle→ready→active transitions, cascade tags, BCC, SAK). | 14443‑3 anticollision | yes |
| CA120.x / CA121.x / CA122.x | The card handles RATS correctly and returns a well-formed ATS (TL, interface bytes, FSCI, FWI/SFGI, historical bytes) for a 4/7/10-byte UID, across the RATS parameter variants. | 14443‑4 activation | yes |
| CA126.x / CA127.x / CA128.x | Consecutive activations of the same card (fixed UID) in a row behave consistently for a 4/7/10-byte UID. | 14443‑3 re-activation | yes |
| CA130.x / CA131.x / CA132.x | The card handles the REQA command correctly in its various forms for a 4/7/10-byte UID (answers idle cards, ignores where it must). | 14443‑3 REQA | yes |
| CA204.x | The card reacts correctly to an error (malformed/out-of-sequence frame) received while in the IDLE state. | 14443‑3 error handling | yes (inject bad frame) |
| CA206.xy | Reaction to an error received in the READY state. | 14443‑3 error handling | yes (inject bad frame) |
| CA207.xy | Reaction to an error in the READY′ state (deeper cascade; 7/10-byte UID). | 14443‑3 error handling | yes |
| CA208.xy | Reaction to an error in the READY″ state (deepest cascade; 10-byte UID). | 14443‑3 error handling | yes |
| CA216.xy / CA217.xy / CA218.xy | Reaction to an error received in the ACTIVE state for a 4/7/10-byte UID. | 14443‑3/‑4 error handling | yes |
| CA226 / CA227 / CA228 | Reaction to an error in the HALT state reached from ACTIVE, for a 4/7/10-byte UID (stays quiet to REQA, wakes to WUPA). | 14443‑3 HALT | yes |
| CA230 / CA231 / CA232 | Reaction to an error in the HALT state reached from the PROTOCOL (part-4) phase, for a 4/7/10-byte UID. | 14443‑3/‑4 HALT | yes |
| CA233.xy | Activation with polling and a PICC reset (the field is dropped and the card re-polled); the card re-activates cleanly. | 14443‑3 + field reset | partial (needs field-drop modelling) |

## Type B — card tests (CBxxx)

> State machine: [Type B card states](#sm-b) (CB204–CB228).


| ID | Requirement (own words) | Spec area | Sim via signal_gen? |
|---|---|---|---|
| CB001 | Basic Type B activation and measured exchange: the card answers REQB/WUPB with a well-formed ATQB, is selected by ATTRIB, and meets the frame-delay/waiting times. | 14443‑3/‑4 + timing | yes |
| CB010.xy | Basic exchange with the minimum and longer frame-delay times toward the card (PCD→PICC). | 14443‑3 FDT | yes |
| CB015.x | Basic exchange using the minimum start-up frame guard time toward the card (SFGT, PCD→PICC). | 14443‑4 SFGT | yes (timing) |
| CB021.x | Basic exchange at the minimum and maximum extra guard time between characters (EGT_PCD). | 14443‑2 EGT | yes (timing) |
| CB025.x | Basic exchange at the minimum and maximum durations of the Start-of-Sequence and End-of-Sequence. | 14443‑2 SoS/EoS | partial (waveform-level timing) |
| CB116 | The card follows the Type B anticollision/selection state machine correctly through a clean ATTRIB selection. | 14443‑3 anticollision | yes |
| CB126.x | Consecutive activations of the same Type B card (fixed PUPI). | 14443‑3 re-activation | yes |
| CB130.x | The card answers REQB in the IDLE and READY states and ignores it once it is active. | 14443‑3 REQB | yes |
| CB150 | The card accepts a C-APDU carried in the ATTRIB higher-layer INF field and answers it. | 14443‑4 ATTRIB INF | yes |
| CB155.x | The card tolerates RFU bits / fields it must ignore in the activation frames and still activates. | 14443‑3/‑4 RFU handling | yes |
| CB204.x | Reaction to an error received in the IDLE state. | 14443‑3 error handling | yes |
| CB206.xy | Reaction to an error received in the READY state. | 14443‑3 error handling | yes |
| CB226.x | Reaction to an error in the HALT state reached from READY. | 14443‑3 HALT | yes |
| CB227.x | Reaction to an error in the HALT state reached from ACTIVE. | 14443‑3 HALT | yes |
| CB228.x | The card's handling of a WUPA (Type A wake-up) while it is a halted Type B card — it must not answer the wrong technology. | 14443‑3 cross-tech | yes |
| CB233.xy | Activation with polling and a PICC reset for Type B. | 14443‑3 + field reset | partial |

## Block protocol (ISO/IEC 14443‑4) — card tests (CCxxx)

> State machine: [Block protocol](#sm-block) · [EMV polling](#sm-emv-poll).


| ID | Requirement (own words) | Spec area | Sim via signal_gen? |
|---|---|---|---|
| CC001.x | The card supports the EMV contactless polling/activation sequence into the block protocol. | EMV CL polling | yes |
| CC101.x | The card correctly handles reception of an empty I-block or an R(NAK) (acknowledges / retransmits as required). | 14443‑4 R-block | yes |
| CC102 | The card supports the presence-check procedure (answers the periodic presence check so the reader knows it is still there). | EMV SB 300 presence check | yes |
| CC110.x | The card correctly receives chained I-blocks from the reader across the range of frame sizes (FSCI/Max_Frame_Size, codes 2 to 9 and above) and reassembles them. | 14443‑4 chaining (PCD→PICC) | yes |
| CC120.x | The card emits APDU answers using different reader frame sizes (FSDI 8 to F), chaining its own long answers to fit. | 14443‑4 chaining (PICC→PCD) | yes |
| CC203.x | The card raises the correct error handling when it receives an I-block that does not indicate chaining where chaining was expected. | 14443‑4 error handling | yes |
| CC206.xy | The card's behaviour after receiving a non-chained I-block carrying an error. | 14443‑4 error handling | yes |
| CC207 | The card correctly manages bit b2 in the PCB of S-blocks (WTX/DESELECT S-block format). | 14443‑4 S-block | yes |
| CC210.xy | The card's error notification and recovery after a chained I-block carrying an error, across frame sizes. | 14443‑4 error recovery | yes |
| CC233.xy | The block protocol continues correctly after a PICC reset, for Type A and Type B. | 14443‑4 + field reset | partial |
| CC241.x | The card rejects/handles activation (installation) commands that arrive during the block-protocol phase. | 14443‑4 state handling | yes |
| CC245.x | The card's behaviour on an error at the very beginning of the block protocol (first I-block). | 14443‑4 error handling | yes |

## Scenarios

The spec lists ~100 numbered Scenarios (flowcharts) that are concrete instances of the test-case families above with specific parameter values (UID size, the `.x`/`.xy` sub-indices, FSCI, etc.). Each scenario is one row of a family table above with the parameters fixed; I have not duplicated all 100 here.

## Mapping to the ProxView conformance suite

My current digital evaluator (`core/src/commonMain/kotlin/proxview/core/conformance/Conformance.kt`) is a **passive** PICC-side check over a sniffed trace, so it overlaps the observable parts of these families:

| ProxView ID | Covers official | Note |
|---|---|---|
| ISO-FRAME-CRC / -CRCA / -CRCB, ISO-FRAME-PAR, ISO-FRAME-SHORT | frame checks inside CA001/CB001 etc. | the per-frame SoF/parity/CRC checks the LT applies |
| ISO-AC-* (ATQA, BCC, CASCADE, UIDSIZE, CT, UID0, SAK-L4) | CA001–003, CA117–118 | values of the anticollision answers |
| ISO-AC-ATQB*, ISO-AC-EATQB | CB001, CB015 | ATQB values, the extended ATQB |
| ISO-ACT-ATS, ISO-ACT-ATS-* | CA001–003 | ATS values |
| ISO-P-PCB, -BLOCKNUM, -FORMED, -WTX, -WTX-RANGE | CA001, CB001 | block protocol of the basic exchange |
| ISO-P-CHAIN, ISO-FRAME-FSIZE | CC110, CC120 | chaining and frame sizes both ways |
| ISO-P-CID, -CID-VALUE, -NAD | section 2.3, CA120 | an EMV reader uses neither |
| ISO-P-DESELECT | CA010, CB010 | answer to S(DESELECT) |
| ISO-T-FDT-A, ISO-T-FWT, EMV-T-FDTA, EMV-T-FWT | CA001, CB001 | answer times of the card |
| EMV-ACT-NOHIGHRATE, -FWI, -SFGI | CA001, CB001, CB015 | limits of a payment card: 106 kbit/s, FWI 7, SFGI 8 |
| ISO-ACT-PARITY-ERR (active-only) | CA206–208, CA216–218, CC206 | needs the bench to drive the bad frame (the signal-generator harness can) |

These test cases judge the card. The cases of the evaluator that judge the reader (polling, RATS, ATTRIB, guard times,
error recovery) have their EMVCo counterpart in the PCD Digital Test Cases, which are not digested here.

PICC Digital and PICC Analogue use some of the same IDs (CA121, CA122, CA126, CA127, CA131, CA132, CB126) for different
tests, so the evaluator names the document with each ID.

**Gap vs full coverage:** the error-state families (CA2xx/CB2xx/CC2xx) and the PICC-reset families (CA233/CB233/CC233) require the bench to *drive* a stimulus (a bad frame, an out-of-sequence command, a field drop). The passive evaluator marks these active-only; the signal-generator harness can script most of them (bad CRC, wrong state frame) and the field-drop ones partially.

_Captured: 60 official test-case families (CA ×32, CB ×16, CC ×12) and the ~100-scenario structure._
