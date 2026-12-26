# Beyond-spec exception tests — reader (PCD)

What a reader does with answers that no card may give. These are **robustness** tests, not conformance: ISO/IEC 14443 and
EMVCo say how a card behaves, and a reader still has to survive one that does not. A Proxmark or another tool plays the
faulty card, ProxView grades the reader's reaction in the capture. In our own words; clauses are bare references.

The card side of the same subject (a faulty reader, `EXC-OVERLONG`, `EXC-RESERVED-PCB`, `EXC-OUT-OF-SEQ`) is in the
evaluator as well. This page is about the reader only.

## What a capture can and cannot show

A sniffer sees the air, not the memory of the reader. **An overflow that has no effect on the air stays unseen**, so a pass
means "no sign of a crash or overflow", never "there is none". What does show:

| Sign | Case |
|---|---|
| The reader uses the wrong answer as if it were good | the case of that answer |
| Nothing comes anymore, the field stays on for over 5 s (the longest waiting time, FWI 14) | `EXC-PCD-ALIVE` fails |
| Its own frames are damaged or longer than the card takes | `EXC-PCD-SOUND` fails |

If the capture simply ends after the wrong answer, `EXC-PCD-ALIVE` says *Not seen*: look at the reader, or keep on recording.
The 5 s need the field watch of the firmware (the `.field` file). Without it a long pause is only told, not failed.
For more than that, watch the reader itself: its log, a debugger, or a build with memory checks.

## Cases

Each case is listed only if the capture has its stimulus, so ordinary captures do not show this group.

| Case | The card sends | Fails if the reader | Reference |
|---|---|---|---|
| `EXC-PCD-UID` | a UID with a wrong check byte, or too short or too long | selects that UID | 14443-3 §6.5.2 |
| `EXC-PCD-SAK` | a SAK of more than one byte, with a right CRC | goes on with RATS or the next level | 14443-3 §6.5.3 |
| `EXC-PCD-CASCADE` | "the UID goes on" at the third level | asks for a fourth level, or sends RATS | 14443-3 §6.5.4 |
| `EXC-PCD-ATS` | an ATS whose TL is not its length, or that is over the reader's FSD | sends PPS or a block | 14443-4 §5.2.1 |
| `EXC-PCD-ATQB` | an ATQB that has not 12 or 13 bytes and the CRC | sends ATTRIB | 14443-3 §7.9 |
| `EXC-PCD-OVERLONG` | a block longer than FSD | goes on (next command or R(ACK)) | 14443-4 §5.1 |
| `EXC-PCD-PCB` | a reserved PCB, an R(NAK), or S(DESELECT) that nobody asked for | goes on | 14443-4 §7.1 |
| `EXC-PCD-CRC` | a block with a wrong CRC, right parity | goes on | 14443-4 §7.5.5 |
| `EXC-PCD-BLOCKNUM` | an I-block with the other number | goes on | 14443-4 §7.5.3 |
| `EXC-PCD-WTXM` | S(WTX) with a multiplier of 0 or 60 to 63 | grants it | 14443-4 §7.3 |
| `EXC-PCD-FWT` | its answer to an APDU after the waiting time (FWT), or none, and no S(WTX) before | uses the late answer | 14443-4 §7.2 |
| `EXC-PCD-CHAIN` | chained blocks with more than 258 bytes for a short APDU, 65538 for an extended one | sends the next command after it | 7816-4 |
| `EXC-PCD-ALIVE` | any of these | does nothing for 5 s with its field on | — |
| `EXC-PCD-SOUND` | any of these | sends damaged or too long frames until the next poll | — |

The last two also watch two stimuli that have no case of their own, because more than one reaction is right:

- reserved values in the ATS: FSCI over 12, FWI 15, SFGI 15
- in an EMV transaction, an answer whose BER-TLV lengths run over its end, or that is nested deeper than 8 levels

### The late answer

- FWT is that of the ATS or ATQB, times the multiplier if the reader has granted an S(WTX).
- An answer counts as late only over 30 ms after FWT: EMV lets a reader wait that much longer (ΔFWT and ΔT_PCD).
- A reader that gives up before the answer comes passes too, if it asks again, deselects, polls anew or drops the field.
- ISO/IEC 14443-4 gives no upper limit for the wait. Many readers wait longer than they must, for a slow card, and fail
  here without any harm: judge them by `EXC-PCD-ALIVE` and `EXC-PCD-SOUND`.

## What a sound reader does

How it recovers is left to the reader. All of these pass:

```mermaid
flowchart TD
    BAD[abnormal answer of the card] --> Q{next from the reader}
    Q -->|the same frame again, R NAK| OK[refused: Pass]
    Q -->|S DESELECT, HLTA, a new poll| OK
    Q -->|field off| OK
    Q -->|the next command, R ACK, the next step| USED[used: Fail]
    Q -->|a frame that fits neither| U[Not seen]
    Q -->|nothing| E{field known to stay on for 5 s?}
    E -->|yes| HANG[EXC-PCD-ALIVE: Fail]
    E -->|no| N[Not seen]
```

EMV is stricter: after a protocol error it wants the reader to end the session. The cases do not ask for that.

## When the sniffer is in doubt

A frame that the sniffer misread looks like one that the card sent wrongly. So that this is not blamed on the reader:

- a wrong CRC counts only if every parity bit is right. Type B has no parity: if the reader goes on, the case is *Not seen*
- a good UID or block with one stray byte behind it is no stimulus, and a UID that is cut off can pass but not fail
- the firmware logs 256 bytes of a frame. For a reader that takes 256 (FSDI 8, the usual one), a block of exactly 256 bytes
  without a right CRC counts as too long

If a case fails, repeat it before you call it a fault of the reader.

## Producing the stimuli

**In simulation**, `tools/pm5_sniff_sim` of the firmware, no hardware:

```
./make_trace.sh pcd_exceptions sound.trace 3 0 20 1              # a reader that refuses all of it
PCDX=1 ./make_trace.sh pcd_exceptions careless.trace 3 0 20 1    # one that goes on
```

With the sniffer of pull request 5 of the firmware, the first passes all 14 cases. The second fails the first 12 and passes
the last two, as it neither hangs nor sends rubbish.
Both are in the tests, `core/src/jvmTest/resources/reader_*.trace`. This shows that the grading works. It says nothing about
a real reader.

**With a real reader**, a Proxmark plays the card. It needs firmware and client with the command `faultsim`:

```
hf 14a faultsim --list           # the faults, the same for type B with hf 14b
hf 14a faultsim                  # all in turn, one per activation
hf 14a faultsim -f late --ms 500 # one of them: the answer 500 ms after the waiting time
```

Hold it to the reader and let it try again until each fault has had its turn, then press Enter. The table tells how often each
was sent, and whether the reader refused it or went on. For the full grading open the capture in ProxView: that of the card
itself (`trace save`), or better that of a second Proxmark that sniffs, as only this one has the field watch for a hang.

| Case | Faults |
|---|---|
| `EXC-PCD-UID` | `uid-bcc`, `uid-short`, `uid-long` |
| `EXC-PCD-SAK`, `EXC-PCD-CASCADE` | `sak-long`, `cascade`. More levels than four: `hf 14a antifuzz` |
| `EXC-PCD-ATS`, `EXC-PCD-ATQB` | `ats-tl`, `ats-long`; `atqb-short`, `atqb-long` |
| `EXC-PCD-OVERLONG` | `overlong` |
| `EXC-PCD-PCB` | `pcb`, `nak`, `deselect` |
| `EXC-PCD-CRC`, `EXC-PCD-BLOCKNUM` | `crc`, `blocknum` |
| `EXC-PCD-WTXM` | `wtx-0`, `wtx-63` |
| `EXC-PCD-FWT` | `late`, `mute` |
| `EXC-PCD-CHAIN` | `chain`, and `chain-long` for a reader with extended length |
| `EXC-PCD-ALIVE`, `EXC-PCD-SOUND` | all of them, and `ats-reserved` |

- The card answers every command with `90 00`. To let some commands pass first: `--after 3`.
- A reader that wants real data gets it from `script run hf_14a_simapdu` (`hf_14b_simapdu`), also with TLV lengths that run
  over the end.
- The PM5 sniffer before pull request 5 of the firmware loses late answers of a type A card: in simulation 0 of 12 seen that
  came 15 or 37 ms late, 12 of 12 with it. The trace of the simulated card has them in any case.
- The command is tested on a PC, not yet on a device with a reader.

Only test readers that are yours or that you may test. A reader that fails may need a restart.
