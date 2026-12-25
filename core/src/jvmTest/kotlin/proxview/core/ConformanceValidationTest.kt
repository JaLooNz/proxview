package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.conformance.Conformance
import proxview.core.conformance.Verdict
import proxview.core.live.CaptureModel
import proxview.core.live.FieldChange
import proxview.core.trace.Crc
import proxview.core.trace.unhex

/**
 * Validates the digital conformance tests the way a Proxmark would: a mix of card emulation and spying. The emulated
 * side sends a chosen stimulus (a clean frame, or a broken one), the capture is what a sniffer would log, and the test
 * must reach the right verdict. The traces are built here, in the device's format, so no hardware is needed.
 */
class ConformanceValidationTest {

    /** Builds a trace in the firmware's `tracelog_hdr_t` format. */
    private class Tape {
        var out = ByteArray(0)
        var t = 0L
        fun frame(response: Boolean, hex: String, gap: Int, crc: Boolean = true, badCrc: Boolean = false, short: Boolean = false, typeB: Boolean = false, badParity: Boolean = false) {
            var d = hex.unhex()
            if (crc || badCrc) {
                var c = (if (typeB) Crc.B else Crc.A).of(d)
                if (badCrc) c = c xor 0x0001        // one wrong bit in the checksum
                d += byteArrayOf((c shr 8).toByte(), c.toByte())
            }
            t += gap
            val duration = if (short) 1000 else (d.size * 9 + 1) * 128
            val field = d.size or if (response) 0x8000 else 0
            out += byteArrayOf(t.toByte(), (t shr 8).toByte(), (t shr 16).toByte(), (t shr 24).toByte(), duration.toByte(), (duration shr 8).toByte(), field.toByte(), (field shr 8).toByte())
            out += d
            out += ByteArray((d.size - 1) / 8 + 1) { b ->
                (0..7).sumOf { i -> if (b * 8 + i < d.size && d[b * 8 + i].countOneBits() % 2 == 0) 0x80 shr i else 0 }.toByte()
            }.also { if (badParity && it.isNotEmpty()) it[0] = (it[0].toInt() xor 0x80).toByte() }
            t += duration
        }
    }

    private fun verdict(tape: Tape, id: String): Verdict {
        val m = CaptureModel()
        m.add(tape.out)
        m.finish()
        return Conformance.evaluate(m).first { it.id == id }.verdict
    }

    /** As verdict, but with the firmware's field-watch channel (on/off events) loaded alongside the trace. */
    private fun verdictF(tape: Tape, fields: List<FieldChange>, id: String): Verdict {
        val m = CaptureModel()
        m.loadField(fields)
        m.add(tape.out)
        m.finish()
        return Conformance.evaluate(m).first { it.id == id }.verdict
    }

    /** A clean type A activation, the emulated card answering in time. */
    private fun activation(): Tape = Tape().apply {
        frame(false, "52", 0, crc = false, short = true)        // WUPA
        frame(true, "0400", 1236, crc = false)                  // ATQA
        frame(false, "9320", 2800, crc = false)                 // anticollision
        frame(true, "11223344", 1172, crc = false)              // UID + BCC (44 = 11^22^33^44)
        frame(false, "93701122334400", 2900)                    // SELECT (CRC added)
        frame(true, "20", 1172)                                 // SAK, part 4
        frame(false, "E080", 2100)                              // RATS
        frame(true, "0578807002", 1300)                         // ATS
    }

    @Test
    fun cleanExchangePassesAndLeavesTheErrorTestForAnActiveRun() {
        val t = activation()
        assertEquals(Verdict.PASS, verdict(t, "ISO-FRAME-CRC"))
        // nothing broken was driven, so the frame-error test waits for an active run
        assertEquals(Verdict.ACTIVE_ONLY, verdict(t, "ISO-FRAME-ERR"))
    }

    @Test
    fun cardStaysSilentToABrokenCommand() {
        // emulate a reader command with a wrong checksum, then the reader simply polls again:
        // the (emulated) card gave no answer, which is the pass condition
        val t = activation()
        t.frame(false, "E080", 3000, badCrc = true)             // broken RATS
        t.frame(false, "52", 3000, crc = false, short = true)   // reader polls again, no card answer between
        assertEquals(Verdict.PASS, verdict(t, "ISO-FRAME-ERR"))
    }

    @Test
    fun answeringABrokenCommandFails() {
        // emulate a card that wrongly answers a command with a bad checksum
        val t = activation()
        t.frame(false, "E080", 3000, badCrc = true)             // broken RATS
        t.frame(true, "0578807002", 1300)                       // the card answered anyway -> fail
        assertEquals(Verdict.FAIL, verdict(t, "ISO-FRAME-ERR"))
    }

    @Test
    fun removalIsSeenWhenPollingResumes() {
        val t = activation()
        t.frame(false, "0200A404000E325041592E5359532E444446303100", 90000)   // an APDU, part 4
        t.frame(true, "026F0A8408A000000000000001900090", 5000)
        // card taken away: the reader goes back to polling
        t.frame(false, "52", 300000, crc = false, short = true)
        assertEquals(Verdict.PASS, verdict(t, "EMV-TX-REMOVAL"))
    }

    @Test
    fun removalWaitsForAnActiveRunWhenTheCardStaysActive() {
        val t = activation()
        t.frame(false, "0200A404000E325041592E5359532E444446303100", 90000)
        t.frame(true, "026F0A8408A000000000000001900090", 5000)
        // capture ends with the card still there
        assertEquals(Verdict.ACTIVE_ONLY, verdict(t, "EMV-TX-REMOVAL"))
    }
    /** A clean activation but with a chosen ATS and RATS, to test the field checks. */
    private fun activationWith(rats: String, ats: String): Tape = Tape().apply {
        frame(false, "52", 0, crc = false, short = true)
        frame(true, "0400", 1236, crc = false)
        frame(false, "9320", 2800, crc = false)
        frame(true, "11223344", 1172, crc = false)
        frame(false, "93701122334400", 2900)
        frame(true, "20", 1172)
        frame(false, rats, 2100)
        frame(true, ats, 1300)
    }

    @Test
    fun atsFrameSizeFieldOutOfRangeFails() {
        // T0 low nibble (FSCI) = 13 is out of the 0..12 range
        val t = activationWith("E080", "057D807002")
        assertEquals(Verdict.FAIL, verdict(t, "ISO-ACT-ATS-FSCI"))
        assertEquals(Verdict.PASS, verdict(t, "ISO-ACT-ATS-TL"))
    }

    @Test
    fun atsLengthByteMismatchFails() {
        // TL says 7 but the frame is 5 bytes
        val t = activationWith("E080", "0778807002")
        assertEquals(Verdict.FAIL, verdict(t, "ISO-ACT-ATS-TL"))
    }

    @Test
    fun ratsFrameSizeOutOfRangeFails() {
        // FSDI = 15 is reserved
        val t = activationWith("E0F0", "0578807002")
        assertEquals(Verdict.FAIL, verdict(t, "ISO-ACT-RATS"))
    }

    @Test
    fun cleanActivationPassesTheAtsAndRatsChecks() {
        val t = activationWith("E080", "0578807002")
        assertEquals(Verdict.PASS, verdict(t, "ISO-ACT-ATS-FSCI"))
        assertEquals(Verdict.PASS, verdict(t, "ISO-ACT-ATS-TL"))
        assertEquals(Verdict.PASS, verdict(t, "ISO-ACT-RATS"))
    }

    @Test
    fun nadTogetherWithChainingFails() {
        val t = activation()
        t.frame(false, "1600A404000E325041592E5359532E444446303100", 9000)   // I-block, NAD + chaining set
        assertEquals(Verdict.FAIL, verdict(t, "ISO-P-NAD"))
    }

    @Test
    fun uidSizeFieldMustMatchTheCascadeDepth() {
        // ATQA says a 7-byte UID (field 1) but the reader ran only one cascade level
        val t = Tape().apply {
            frame(false, "52", 0, crc = false, short = true)
            frame(true, "4400", 1236, crc = false)
            frame(false, "9320", 2800, crc = false)
            frame(true, "11223344", 1172, crc = false)
            frame(false, "93701122334400", 2900)
            frame(true, "20", 1172)
        }
        assertEquals(Verdict.FAIL, verdict(t, "ISO-AC-UIDSIZE"))
    }

    @Test
    fun wtxMultiplierOutOfRangeFails() {
        val t = activation()
        // S(WTX) from the card with multiplier 0 (must be 1..59)
        t.frame(true, "F200", 9000)
        assertEquals(Verdict.FAIL, verdict(t, "ISO-P-WTX-RANGE"))
    }
    @Test
    fun atsMustAdvertiseCidWhenTheReaderUsesIt() {
        // ATS with TC(1) = 0 (no CID, no NAD), but the reader addresses the card with a CID
        val t = activationWith("E080", "0570800000")
        t.frame(false, "0A00A404000E325041592E5359532E444446303100", 9000)   // I-block with CID set
        assertEquals(Verdict.FAIL, verdict(t, "ISO-ACT-ATS-TC"))
    }

    @Test
    fun cleanActivationPassesTheTcCheck() {
        // the standard activation's ATS advertises CID; no CID is used, so it passes either way
        assertEquals(Verdict.PASS, verdict(activation(), "ISO-ACT-ATS-TC"))
    }

    @Test
    fun secondActivationWhileActiveFails() {
        val t = activation()
        t.frame(false, "E080", 5000)       // RATS again, no DESELECT in between
        t.frame(true, "0578807002", 1300)
        assertEquals(Verdict.FAIL, verdict(t, "ISO-P-ACT-ONCE"))
    }

    @Test
    fun ppseSelectionNotAcceptedFails() {
        val t = activation()
        t.frame(false, "0200A404000E325041592E5359532E444446303100", 90000)   // SELECT PPSE
        t.frame(true, "026A82", 5000)                                         // 6A82: not found
        assertEquals(Verdict.FAIL, verdict(t, "EMV-TX-PPSE-OK"))
    }
    @Test
    fun acceptedTransactionGradesSelectAndGpo() {
        val t = activation()
        t.frame(false, "0200A404000E325041592E5359532E444446303100", 90000)   // SELECT PPSE
        t.frame(true, "029000", 5000)                                         // 9000
        t.frame(false, "0300A4040007A000000003101000", 5000)                  // SELECT AID A0000000031010
        t.frame(true, "039000", 5000)                                         // 9000
        t.frame(false, "0280A8000002830000", 5000)                            // GET PROCESSING OPTIONS
        t.frame(true, "027705820239009000", 5000)                             // 77 template: AIP 3900, then 9000
        t.frame(false, "0300B2010C00", 5000)                                  // READ RECORD SFI 1 rec 1
        t.frame(true, "0370035A01109000", 5000)
        t.frame(false, "0200B2011400", 5000)                                  // READ RECORD SFI 2 rec 1
        t.frame(true, "0270035701209000", 5000)
        t.frame(false, "0300B2021400", 5000)                                  // READ RECORD SFI 2 rec 2
        t.frame(true, "0370038C01309000", 5000)
        t.frame(false, "0280AE800002000000", 5000)                            // GENERATE AC (ARQC)
        t.frame(true, "029000", 5000)                                         // 9000
        assertEquals(Verdict.PASS, verdict(t, "EMV-TX-PPSE-OK"))
        assertEquals(Verdict.PASS, verdict(t, "EMV-TX-AID-OK"))
        assertEquals(Verdict.PASS, verdict(t, "EMV-TX-GPO-OK"))
        assertEquals(Verdict.PASS, verdict(t, "EMV-TX-AIP"))
        assertEquals(Verdict.PASS, verdict(t, "EMV-TX-READ"))
        assertEquals(Verdict.PASS, verdict(t, "EMV-TX-GAC"))
    }
    @Test
    fun sakMustMarkPart4WhenRatsIsSent() {
        val t = Tape().apply {
            frame(false, "52", 0, crc = false, short = true)
            frame(true, "0400", 1236, crc = false)
            frame(false, "9320", 2800, crc = false)
            frame(true, "11223344", 1172, crc = false)
            frame(false, "93701122334400", 2900)
            frame(true, "00", 1172)              // SAK without the ISO/IEC 14443-4 bit
            frame(false, "E080", 2100)           // yet the reader sends RATS
            frame(true, "0578807002", 1300)
        }
        assertEquals(Verdict.FAIL, verdict(t, "ISO-AC-SAK-L4"))
    }

    @Test
    fun cascadeTagAsAFirstUidByteFails() {
        val t = Tape().apply {
            frame(false, "52", 0, crc = false, short = true)
            frame(true, "0400", 1236, crc = false)
            frame(false, "9320", 2800, crc = false)
            frame(true, "8811223388", 1172, crc = false)   // single level but starts with the cascade tag 0x88
            frame(false, "93708811223388", 2900)
            frame(true, "20", 1172)
        }
        assertEquals(Verdict.FAIL, verdict(t, "ISO-AC-UID0"))
    }

    @Test
    fun blockWithTheWrongCidFails() {
        val t = activationWith("E081", "0578807002")      // RATS assigns CID 1
        t.frame(false, "0A02A404000E325041592E5359532E444446303100", 9000)   // I-block with CID 2
        assertEquals(Verdict.FAIL, verdict(t, "ISO-P-CID-VALUE"))
    }

    @Test
    fun startupGuardTimeOutOfRangeFails() {
        // TB(1) low nibble (SFGI) = 15 is reserved
        val t = activationWith("E080", "0578808F02").ppse()
        assertEquals(Verdict.FAIL, verdict(t, "EMV-ACT-SFGI"))
    }

    @Test
    fun atqbMaxFrameSizeOutOfRangeFails() {
        // type B: ATQB protocol info frame-size code = 13 is out of the 0..12 range
        val t = Tape().apply {
            frame(false, "050000", 0, typeB = true)                       // REQB
            frame(true, "50000000000000000000D000", 2304, typeB = true)   // ATQB, frame size code 13
        }
        assertEquals(Verdict.FAIL, verdict(t, "ISO-AC-ATQB-FSCI"))
    }
    @Test
    fun readerParityErrorFails() {
        val t = activation()
        t.frame(false, "0200A404000E325041592E5359532E444446303100", 9000, badParity = true)
        assertEquals(Verdict.FAIL, verdict(t, "ISO-H-PARITY"))
    }

    @Test
    fun cardSilentToAParityErrorPasses() {
        // a driven parity error (data and CRC intact, one parity bit flipped) the card does not answer
        val t = activation()
        t.frame(false, "0200A404000E325041592E5359532E444446303100", 9000, badParity = true)
        t.frame(false, "52", 9000, crc = false, short = true)   // reader polls again, no card answer between
        assertEquals(Verdict.PASS, verdict(t, "ISO-ACT-PARITY-ERR"))
    }

    @Test
    fun cardAnsweringAParityErrorFails() {
        val t = activation()
        t.frame(false, "0200A404000E325041592E5359532E444446303100", 9000, badParity = true)
        t.frame(true, "026F0A8408A000000000000001900090", 5000)  // card answers the broken frame
        assertEquals(Verdict.FAIL, verdict(t, "ISO-ACT-PARITY-ERR"))
    }

    @Test
    fun recoveryWithRnakPasses() {
        val t = activation()
        t.frame(false, "0200B0", 9000)   // reader I-block, card answer lost
        t.frame(false, "B2", 20000)      // R(NAK) after the waiting time
        t.frame(true, "A2", 1300)        // card R(ACK), resynchronised
        assertEquals(Verdict.PASS, verdict(t, "ISO-P-RECOVERY"))
    }

    @Test
    fun timeoutWhenCommandGoesUnansweredPasses() {
        val t = activation()
        t.frame(false, "0200B0", 9000)    // command, card answer lost
        t.frame(false, "0300B0", 20000)   // reader sends the next command, no card answer between
        assertEquals(Verdict.PASS, verdict(t, "ISO-P-TIMEOUT"))
    }

    @Test
    fun noParityStimulusLeavesTheTestActive() {
        // a clean activation drove no parity error, so the test waits for an active run
        assertEquals(Verdict.ACTIVE_ONLY, verdict(activation(), "ISO-ACT-PARITY-ERR"))
    }

    /** An activation, then (after a big gap, the field having dropped) a re-poll the card answers. */
    private fun fieldDropAndRecover(): Tape = activation().apply {
        frame(false, "52", 2_000_000, crc = false, short = true)   // re-poll after the field returned
        frame(true, "0400", 1236, crc = false)                     // card answers again
    }

    @Test
    fun fieldResetTimeInRangePasses() {
        // field off for ~7.4 ms (inside the reset window), on before and after
        val fields = listOf(FieldChange(0, true, 1000), FieldChange(900_000, false, 0), FieldChange(1_000_000, true, 1000))
        assertEquals(Verdict.PASS, verdictF(fieldDropAndRecover(), fields, "EMV-F-RESET"))
    }

    @Test
    fun fieldPowerOffTimePasses() {
        // field off for ~18 ms (longer than a reset): the power-off window
        val fields = listOf(FieldChange(0, true, 1000), FieldChange(900_000, false, 0), FieldChange(1_150_000, true, 1000))
        assertEquals(Verdict.PASS, verdictF(fieldDropAndRecover(), fields, "EMV-F-OFF"))
    }

    @Test
    fun rfResetGradedWhenTheCardRecovers() {
        val fields = listOf(FieldChange(0, true, 1000), FieldChange(900_000, false, 0), FieldChange(1_000_000, true, 1000))
        assertEquals(Verdict.PASS, verdictF(fieldDropAndRecover(), fields, "EMV-RF-RESET"))
    }

    @Test
    fun rfResetStaysActiveWithoutAFieldDrop() {
        assertEquals(Verdict.ACTIVE_ONLY, verdict(activation(), "EMV-RF-RESET"))
    }

    /** Two cards collide in the anticollision answer (wrong BCC); the reader resolves it by raising NVB. */
    private fun collisionResolved(): Tape = Tape().apply {
        frame(false, "52", 0, crc = false, short = true)       // WUPA
        frame(true, "4400", 1236, crc = false)                 // ATQA
        frame(false, "9320", 2800, crc = false)                // anticollision, NVB 0x20
        frame(true, "1177777700", 1172, crc = false)           // collided answer, BCC wrong (two UIDs OR'd)
        frame(false, "9350112233", 2900, crc = false)         // anticollision, NVB 0x50: higher bits fixed
        frame(true, "4400", 1172, crc = false)                 // card 1 answers the bits above the collision
        frame(false, "93701122334400", 2900)                   // full SELECT, NVB 0x70
        frame(true, "20", 1172)                                // SAK
    }

    @Test
    fun collisionResolvedPasses() {
        assertEquals(Verdict.PASS, verdict(collisionResolved(), "ISO-AC-COLL"))
        assertEquals(Verdict.PASS, verdict(collisionResolved(), "EMV-ACT-COLL"))
    }

    @Test
    fun collisionIsNotCountedAsABccFault() {
        // the collided answer is excluded from the BCC check (it is a collision, not a BCC fault),
        // and it was the only anticollision answer, so nothing remains to judge
        assertEquals(Verdict.NOT_OBSERVED, verdict(collisionResolved(), "ISO-AC-BCC"))
    }

    @Test
    fun noCollisionLeavesItActive() {
        assertEquals(Verdict.ACTIVE_ONLY, verdict(activation(), "ISO-AC-COLL"))
    }

    /** The reader resolves n cards one at a time: each round the still-present cards collide (bad BCC),
     * the reader raises NVB and selects one, reads its SAK and halts it, then re-polls. */
    private fun resolveNCards(n: Int): Tape = Tape().apply {
        frame(false, "52", 0, crc = false, short = true)
        frame(true, "4400", 1236, crc = false)
        for (sel in 0 until n) {
            frame(false, "9320", 2800, crc = false)              // anticollision, NVB 0x20
            if (n - sel > 1) {
                frame(true, "1077777700", 1172, crc = false)     // collided answer of the cards still present
                frame(false, "9350107777", 2000, crc = false)    // raise NVB 0x50: select higher UID bits
                frame(true, "7700", 1172, crc = false)           // one card answers the remaining bits
            } else {
                frame(true, "1055667754", 1172, crc = false)     // the last card, alone, good BCC
            }
            frame(false, "93701055667754", 2900)                 // full SELECT, NVB 0x70
            frame(true, "20", 1172)                              // SAK
            frame(false, "5000", 2000)                           // HALT the selected card
            if (sel < n - 1) frame(false, "52", 2000, crc = false, short = true)  // re-poll for the rest
        }
    }

    @Test
    fun extendedAtqbGrades() {
        // REQB asks for the extended ATQB; the card returns a 13-byte ATQB with a 4th protocol-info byte (SFGI)
        val t = Tape().apply {
            frame(false, "050010", 0, typeB = true)                     // REQB, extended-ATQB bit
            frame(true, "50112233440000000077 81C150".filterNot { it == ' ' }, 2304, typeB = true)
        }
        assertEquals(Verdict.PASS, verdict(t, "ISO-AC-EATQB"))
        assertEquals(Verdict.PASS, verdict(t, "ISO-AC-ATQB-LEN"))
    }

    @Test
    fun aBadExtendedAtqbSfgiFails() {
        val t = Tape().apply {
            frame(false, "050010", 0, typeB = true)
            frame(true, "5011223344000000007781C1F0", 2304, typeB = true)  // SFGI 15, out of range
        }
        assertEquals(Verdict.FAIL, verdict(t, "ISO-AC-EATQB"))
    }

    /** A FeliCa session: Polling, its response (IDm/PMm), then a command and its response. Real frames
     *  from the signal generator, so the FeliCa CRC-16 and the length bytes are valid. */
    private fun felicaSession(): Tape = Tape().apply {
        frame(false, "B24D06 00 FFFF 0000 0921".filterNot { it == ' ' }, 0, crc = false)                       // Polling
        frame(true, "B24D12 01 012E3C1122334455 0120220427674EFF D592".filterNot { it == ' ' }, 32768, crc = false)  // Polling response
        frame(false, "B24D23 26 012E3C1122334455 467CC254F81BE8E78D765A2E63339FC99A66320DB73158A35A 2CA5".filterNot { it == ' ' }, 8000, crc = false)  // a command, code 0x26
        frame(true, "B24D21 27 012E3C1122334455 B454110E827441213DDC8770E93EA141E1FC673E017E97 8E3D".filterNot { it == ' ' }, 8000, crc = false)  // its response, code 0x27
    }

    @Test
    fun exceptionStimuliGrade() {
        // beyond-spec frames an emulated reader sends; a compliant card stays silent
        val t = Tape().apply {
            frame(false, "52", 0, crc = false, short = true)      // WUPA (type A established)
            frame(true, "0400", 1236, crc = false)                // ATQA
            frame(false, "400000", 9000)                          // reserved PCB, unanswered (HALT follows)
            frame(false, "5000", 9000)                            // HALT
            frame(false, "0200B000", 9000)                        // out-of-sequence I-block while halted, unanswered
        }
        assertEquals(Verdict.PASS, verdict(t, "EXC-RESERVED-PCB"))
        assertEquals(Verdict.PASS, verdict(t, "EXC-OUT-OF-SEQ"))
    }

    @Test
    fun aCardAnsweringAReservedPcbFails() {
        val t = Tape().apply {
            frame(false, "52", 0, crc = false, short = true)
            frame(true, "0400", 1236, crc = false)
            frame(false, "400000", 9000)
            frame(true, "029000", 5000)                           // the card wrongly answers it
        }
        assertEquals(Verdict.FAIL, verdict(t, "EXC-RESERVED-PCB"))
    }

    @Test
    fun felicaSessionGrades() {
        val t = felicaSession()
        assertEquals(Verdict.PASS, verdict(t, "FELICA-FRAME-LEN"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-FRAME-CRC"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-POLL"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-POLL-REQUEST"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-POLL-RESP"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-CMD-RESP"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-IDM"))
    }

    @Test
    fun felicaTransactionGrades() {
        // Polling, Request Service (03), Read Without Encryption (06/07) with success status flags
        val t = Tape().apply {
            frame(false, "B24D06 00 FFFF 0000 0921".filterNot { it == ' ' }, 0, crc = false)
            frame(true, "B24D12 01 012E3C1122334455 0120220427674EFF D592".filterNot { it == ' ' }, 32768, crc = false)
            frame(true, "B24D0D 03 012E3C1122334455 01 FFFF 3998".filterNot { it == ' ' }, 8000, crc = false)
            frame(false, "B24D10 06 012E3C1122334455 01 0900 01 8000 7099".filterNot { it == ' ' }, 8000, crc = false)
            frame(true, "B24D1D 07 012E3C1122334455 0000 01 000102030405060708090A0B0C0D0E0F 56D6".filterNot { it == ' ' }, 8000, crc = false)
            // Write Without Encryption (08) / response (09), success status
            frame(false, "B24D20 08 012E3C1122334455 01 0900 01 8000 00000000000000000000000000000000 0220".filterNot { it == ' ' }, 8000, crc = false)
            frame(true, "B24D0C 09 012E3C1122334455 0000 4223".filterNot { it == ' ' }, 8000, crc = false)
            // Request System Code (0c) / response (0d): one system code 0003
            frame(false, "B24D0A 0C 012E3C1122334455 3D93".filterNot { it == ' ' }, 8000, crc = false)
            frame(true, "B24D0D 0D 012E3C1122334455 01 0003 0462".filterNot { it == ' ' }, 8000, crc = false)
        }
        assertEquals(Verdict.PASS, verdict(t, "FELICA-SERVICE"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-READ"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-WRITE"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-SYSTEM"))
        assertEquals(Verdict.PASS, verdict(t, "FELICA-STATUS"))
    }

    @Test
    fun felicaBadChecksumFails() {
        val t = Tape().apply {
            frame(false, "B24D06 00 FFFF 0000 0921".filterNot { it == ' ' }, 0, crc = false)
            frame(true, "B24D12 01 012E3C1122334455 0120220427674EFF D500".filterNot { it == ' ' }, 32768, crc = false)  // CRC byte corrupted
        }
        assertEquals(Verdict.FAIL, verdict(t, "FELICA-FRAME-CRC"))
    }

    @Test
    fun noFelicaMeansNoFelicaSection() {
        // a plain type A activation has no FeliCa, so the FeliCa cases are absent (not NOT_OBSERVED rows)
        assertTrue(Conformance.evaluate(CaptureModel().apply { add(activation().out); finish() }).none { it.id.startsWith("FELICA") })
    }

    @Test
    fun readerResolvesTwoToFiveCards() {
        for (n in 2..5) {
            assertEquals(Verdict.PASS, verdict(resolveNCards(n), "ISO-AC-COLL"), "n=$n")
            assertEquals(Verdict.PASS, verdict(resolveNCards(n), "EMV-ACT-COLL"), "n=$n")
        }
    }

    @Test
    fun aRealBccFaultWithNoResolutionStillFails() {
        // a wrong BCC with no SELECT after it is a genuine fault, not a collision
        val t = Tape().apply {
            frame(false, "52", 0, crc = false, short = true)
            frame(true, "4400", 1236, crc = false)
            frame(false, "9320", 2800, crc = false)
            frame(true, "1122334400", 1172, crc = false)       // wrong BCC, nothing resolves it
        }
        assertEquals(Verdict.FAIL, verdict(t, "ISO-AC-BCC"))
    }

    @Test
    fun anticollisionLoopNotCompletedFails() {
        // the reader starts an anticollision at level 1 but never sends the full SELECT (NVB 0x70)
        val t = Tape().apply {
            frame(false, "52", 0, crc = false, short = true)
            frame(true, "4400", 1236, crc = false)
            frame(false, "9320", 2800, crc = false)
            frame(true, "11223344", 1172, crc = false)
            frame(false, "9340112233", 2000, crc = false)   // ANTICOLLISION command, partial, no SELECT
        }
        assertEquals(Verdict.FAIL, verdict(t, "ISO-H-ANTICOLL"))
    }

    @Test
    fun wtxNeverGrantedFails() {
        val t = activation()
        t.frame(false, "0200A404000E31", 9000)  // reader I-block (command)
        t.frame(true, "F201", 9000)             // card asks for WTX (CRC added -> F2019140)
        t.frame(false, "0200B201", 9000)        // reader sends the next command, no grant
        assertEquals(Verdict.FAIL, verdict(t, "ISO-H-WTX-GRANT"))
    }
    @Test
    fun readerSelectsThePaymentAid() {
        val t = activation()
        t.frame(false, "0200A404000E325041592E5359532E444446303100", 9000)   // SELECT PPSE
        t.frame(true, "026F0A8408A000000000000001900090", 5000)
        t.frame(false, "0300A4040007A000000003101000", 9000)                 // SELECT AID
        assertEquals(Verdict.PASS, verdict(t, "EMV-TX-AID"))
    }

    @Test
    fun highRateNotFlaggedOnANonEmvCard() {
        // a card that offers higher bit rates (TA(1)=0x77) but no EMV transaction: the EMV-only
        // rate check does not apply, so it is not a fail
        val t = activationWith("E080", "0578777002")
        assertEquals(Verdict.NOT_OBSERVED, verdict(t, "EMV-ACT-NOHIGHRATE"))
    }

    @Test
    fun foreignCaptureIsNotGraded() {
        // an LF-ish / non-14443 stream: a handful of random frames, mostly unrecognised
        val t = Tape().apply {
            frame(false, "A1B2C3D4E5", 0, crc = false)
            frame(true, "1122334455", 2000, crc = false)
            frame(false, "66778899AA", 2000, crc = false)
            frame(true, "BBCCDDEEFF", 2000, crc = false)
            frame(false, "0102030405", 2000, crc = false)
        }
        val m = proxview.core.live.CaptureModel(); m.add(t.out); m.finish()
        val r = Conformance.evaluate(m)
        assertEquals(1, r.size)
        assertEquals("INPUT-14443", r[0].id)
        assertEquals(Verdict.NOT_OBSERVED, r[0].verdict)
    }
    @Test
    fun pollingTypeBBeforeTypeAFails() {
        val t = Tape().apply {
            frame(false, "050000", 0, typeB = true)                        // REQB first
            frame(true, "50000000000000000000A000", 2304, typeB = true)    // ATQB
            frame(false, "26", 90000, crc = false, short = true)           // then REQA
            frame(true, "0400", 1236, crc = false)
        }
        assertEquals(Verdict.FAIL, verdict(t, "EMV-POLL-ORDER"))
    }
    @Test
    fun wellFormedWupbGradesReqb() {
        val t = Tape().apply {
            frame(false, "050008", 0, typeB = true)                        // WUPB (PARAM bit 0x08)
            frame(true, "50000000000000000000A000", 2304, typeB = true)    // ATQB
        }
        assertEquals(Verdict.PASS, verdict(t, "ISO-AC-REQB"))
    }
    @Test
    fun noTypeBPollLeavesReqbNotObserved() {
        val t = Tape().apply {
            frame(false, "26", 0, crc = false, short = true)               // REQA only, no type B
            frame(true, "0400", 1236, crc = false)
        }
        assertEquals(Verdict.NOT_OBSERVED, verdict(t, "ISO-AC-REQB"))
    }
    @Test
    fun answeredPollGradesPresence() {
        val t = Tape().apply {
            frame(false, "26", 0, crc = false, short = true)               // REQA
            frame(true, "0400", 1236, crc = false)                         // ATQA — a card is present
        }
        assertEquals(Verdict.PASS, verdict(t, "EMV-PRESENCE"))
    }
    @Test
    fun pollWithoutAnswerLeavesPresenceNotObserved() {
        val t = Tape().apply {
            frame(false, "26", 0, crc = false, short = true)               // REQA, nothing answers
            frame(false, "26", 90000, crc = false, short = true)
        }
        assertEquals(Verdict.NOT_OBSERVED, verdict(t, "EMV-PRESENCE"))
    }

    // ---- limits and rules checked against the EMVCo test documents ----

    /** The reader selects the PPSE and the card accepts it, which makes it an EMV transaction. */
    private fun Tape.ppse(typeB: Boolean = false) = apply {
        frame(false, "0200A404000E325041592E5359532E444446303100", 90000, typeB = typeB)
        frame(true, "029000", 5000, typeB = typeB)
    }

    private fun activationB(atqb: String, attrib: String = "1D112233440008" + "0100") = Tape().apply {
        frame(false, "050008", 0, typeB = true)
        frame(true, atqb, 3000, typeB = true)
        frame(false, attrib, 9000, typeB = true)
        frame(true, "00", 3000, typeB = true)
    }

    private val atqb = "501122334400000000"

    @Test
    fun frameSizeLimitsTheSideThatAnnouncedIt() {
        // the card takes 32 bytes (FSCI 2), the reader 256 (FSDI 8)
        val long = "00".repeat(60)
        val card = activationWith("E080", "0572807002")
        card.frame(false, "0200B0", 90000)
        card.frame(true, "02$long", 5000)
        assertEquals(Verdict.PASS, verdict(card, "ISO-FRAME-FSIZE"))
        val reader = activationWith("E080", "0572807002")
        reader.frame(false, "02$long", 90000)
        reader.frame(true, "029000", 5000)
        assertEquals(Verdict.FAIL, verdict(reader, "ISO-FRAME-FSIZE"))
        // type B: the ATQB announces 32 bytes, the ATTRIB 256
        val b = activationB(atqb + "002171")
        b.frame(false, "02$long", 90000, typeB = true)
        assertEquals(Verdict.FAIL, verdict(b, "ISO-FRAME-FSIZE"))
        val larger = activationWith("E080", "057C807002")
        larger.frame(false, "02" + "00".repeat(300), 90000)
        assertEquals(Verdict.PASS, verdict(larger, "ISO-FRAME-FSIZE"))
    }

    @Test
    fun blockNumbersAreCompared() {
        fun exchange(vararg pcb: String) = activation().apply { pcb.forEachIndexed { i, p -> frame(i % 2 == 1, p + "9000", 9000) } }
        assertEquals(Verdict.PASS, verdict(exchange("02", "02", "03", "03", "02", "02"), "ISO-P-BLOCKNUM"))
        // the card answers with the other number
        assertEquals(Verdict.FAIL, verdict(exchange("02", "03"), "ISO-P-BLOCKNUM"))
        // the reader does not go on to the next one, or does not begin with 0
        assertEquals(Verdict.FAIL, verdict(exchange("02", "02", "02", "02"), "ISO-P-BLOCKNUM"))
        assertEquals(Verdict.FAIL, verdict(exchange("03", "03"), "ISO-P-BLOCKNUM"))
        assertEquals(Verdict.NOT_OBSERVED, verdict(activation(), "ISO-P-BLOCKNUM"))
    }

    @Test
    fun blockNumbersAfterALostBlockAreRight() {
        val t = activation()
        t.frame(false, "0200B0", 9000)              // the card does not get it
        t.frame(false, "B2", 600_000)
        t.frame(true, "A3", 3000)                   // nothing received yet
        t.frame(false, "0200B0", 9000)              // sent once more
        t.frame(true, "029000", 5000)
        assertEquals(Verdict.PASS, verdict(t, "ISO-P-BLOCKNUM"))
        assertEquals(Verdict.PASS, verdict(t, "ISO-P-RECOVERY"))
    }

    @Test
    fun chainedBlocksNeedAnAcknowledgement() {
        // the reader chains
        fun reader(answer: String) = activation().apply {
            frame(false, "1200A404", 90000)
            frame(true, answer, 5000)
            frame(false, "030000", 9000)
            frame(true, "039000", 5000)
        }
        assertEquals(Verdict.PASS, verdict(reader("A2"), "ISO-P-CHAIN"))
        assertEquals(Verdict.FAIL, verdict(reader("A3"), "ISO-P-CHAIN"))
        assertEquals(Verdict.FAIL, verdict(reader("029000"), "ISO-P-CHAIN"))
        // the card chains
        fun card(next: String) = activation().apply {
            frame(false, "0200B0", 90000)
            frame(true, "120102", 5000)
            frame(false, next, 9000)
            frame(true, "039000", 5000)
        }
        assertEquals(Verdict.PASS, verdict(card("A3"), "ISO-P-CHAIN"))
        assertEquals(Verdict.FAIL, verdict(card("0300B0"), "ISO-P-CHAIN"))
        assertEquals(Verdict.NOT_OBSERVED, verdict(activation().ppse(), "ISO-P-CHAIN"))
    }

    @Test
    fun presenceCheckIsNoRecovery() {
        val t = activation().ppse()                 // the last block of the card has number 0
        repeat(3) {
            t.frame(false, "B3", 9000)
            t.frame(true, "A2", 3000)
        }
        t.frame(false, "B3", 9000)                  // the card is gone
        t.frame(false, "B3", 600_000)
        for (id in listOf("ISO-P-RECOVERY", "ISO-H-RNAK")) assertEquals(Verdict.ACTIVE_ONLY, verdict(t, id), id)
        // the number of the last block: send it once more
        val again = activation().ppse()
        again.frame(false, "B2", 9000)
        again.frame(true, "029000", 3000)
        for (id in listOf("ISO-P-RECOVERY", "ISO-H-RNAK")) assertEquals(Verdict.PASS, verdict(again, id), id)
    }

    @Test
    fun paymentCardTimesHaveTheirOwnLimits() {
        // FWI 7 and SFGI 8 are the most
        val most = activationWith("E080", "0578807802").ppse()
        assertEquals(Verdict.PASS, verdict(most, "EMV-ACT-FWI"))
        assertEquals(Verdict.PASS, verdict(most, "EMV-ACT-SFGI"))
        val over = activationWith("E080", "0578808902").ppse()
        assertEquals(Verdict.FAIL, verdict(over, "EMV-ACT-FWI"))
        assertEquals(Verdict.FAIL, verdict(over, "EMV-ACT-SFGI"))
        // ISO/IEC 14443 allows it, and another card is not held to the limits of a payment card
        assertEquals(Verdict.PASS, verdict(over, "ISO-ACT-ATS-FWI"))
        assertEquals(Verdict.NOT_OBSERVED, verdict(activationWith("E080", "0578808902"), "EMV-ACT-FWI"))
        val access = activationWith("E080", "0578777002")
        access.frame(false, "0200A404000AA000000440000101000100", 9000)     // SELECT of an access card
        assertEquals(Verdict.NOT_OBSERVED, verdict(access, "EMV-ACT-NOHIGHRATE"))
    }

    @Test
    fun paymentCardOfTypeBIsJudgedToo() {
        val good = activationB(atqb + "008171").ppse(typeB = true)
        for (id in listOf("EMV-ACT-FWI", "EMV-ACT-NOHIGHRATE")) assertEquals(Verdict.PASS, verdict(good, id), id)
        val bad = activationB(atqb + "7781E190").ppse(typeB = true)
        for (id in listOf("EMV-ACT-FWI", "EMV-ACT-NOHIGHRATE", "EMV-ACT-SFGI")) assertEquals(Verdict.FAIL, verdict(bad, id), id)
    }

    @Test
    fun waitingTimeExtensionHasAnEmvLimit() {
        fun extended(ats: String) = activationWith("E080", ats).ppse().apply {
            frame(false, "0300B0", 9000)
            frame(true, "F202", 5000)
            frame(false, "F202", 9000)
            frame(true, "039000", 5000)
        }
        assertEquals(Verdict.PASS, verdict(extended("0578806002"), "EMV-T-FWT"))     // FWI 6, twice
        assertEquals(Verdict.FAIL, verdict(extended("0578807002"), "EMV-T-FWT"))     // FWI 7, twice
    }

    @Test
    fun largeFrameSizeCodesAreValid() {
        assertEquals(Verdict.PASS, verdict(activationWith("E080", "057C807002"), "ISO-ACT-ATS-FSCI"))
        assertEquals(Verdict.PASS, verdict(activationWith("E0C0", "0578807002"), "ISO-ACT-RATS"))
        assertEquals(Verdict.PASS, verdict(activationB(atqb + "00C171"), "ISO-AC-ATQB-FSCI"))
    }

    @Test
    fun attribFrameSizeIsNotItsBitRate() {
        // 848 kbit/s both ways, 256 bytes
        assertEquals(Verdict.PASS, verdict(activationB(atqb + "008171", "1D1122334400F80100"), "ISO-AC-ATTRIB-PARAM"))
        assertEquals(Verdict.FAIL, verdict(activationB(atqb + "008171", "1D11223344000F0100"), "ISO-AC-ATTRIB-PARAM"))
    }

    @Test
    fun atqaContentIsChecked() {
        fun atqa(hex: String) = Tape().apply {
            frame(false, "52", 0, crc = false, short = true)
            frame(true, hex, 1236, crc = false)
            frame(false, "9320", 2800, crc = false)
            frame(true, "1122334444", 1172, crc = false)
            frame(false, "93701122334444", 2900)
            frame(true, "20", 1172)
        }
        assertEquals(Verdict.PASS, verdict(atqa("0403"), "ISO-AC-ATQA"))
        // a reserved UID size, no or two bits for the anticollision, something in the reserved half
        for (h in listOf("C400", "0000", "0C00", "0410")) assertEquals(Verdict.FAIL, verdict(atqa(h), "ISO-AC-ATQA"), h)
        assertEquals(Verdict.FAIL, verdict(atqa("C400"), "ISO-AC-UIDSIZE"))
        // the ATQA of two cards at once is a mix
        assertEquals(Verdict.PASS, verdict(collisionResolved(), "ISO-AC-ATQA"))
        assertEquals(Verdict.NOT_OBSERVED, verdict(collisionResolved(), "ISO-AC-UIDSIZE"))
    }

    @Test
    fun pollsWithoutAnAnswerCount() {
        val t = Tape().apply {
            frame(false, "52", 0, crc = false, short = true)
            frame(false, "050008", 90000, typeB = true)
        }
        assertEquals(Verdict.PASS, verdict(t, "EMV-POLL-AB"))
        assertEquals(Verdict.PASS, verdict(t, "EMV-POLL-SEQ"))
        // type A had no answer, type B had one, then a type A card came
        t.frame(true, atqb + "008171", 3000, typeB = true)
        t.frame(false, "52", 90000, crc = false, short = true)
        t.frame(true, "0400", 1236, crc = false)
        assertEquals(Verdict.PASS, verdict(t, "EMV-POLL-ORDER"))
        assertEquals(Verdict.NOT_OBSERVED, verdict(activation(), "EMV-POLL-AB"))
    }

    @Test
    fun suspendOfTheFieldIsAllowedWhilePolling() {
        val fields = listOf(FieldChange(0, true, 1000), FieldChange(900_000, false, 0), FieldChange(900_000 + 12 * 13560, true, 1000))
        val polling = Tape().apply {
            frame(false, "52", 100_000, crc = false, short = true)
            frame(false, "050008", 90000, typeB = true)
            frame(false, "52", 1_000_000, crc = false, short = true)
        }
        assertEquals(Verdict.PASS, verdictF(polling, fields, "EMV-F-OFF"))
        // after a card 12 ms are too long for a reset and too short for a power-off
        assertEquals(Verdict.FAIL, verdictF(fieldDropAndRecover(), fields, "EMV-F-OFF"))
    }
}
