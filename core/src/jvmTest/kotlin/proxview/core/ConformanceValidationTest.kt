package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import proxview.core.conformance.Conformance
import proxview.core.conformance.Verdict
import proxview.core.live.CaptureModel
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
        fun frame(response: Boolean, hex: String, gap: Int, crc: Boolean = true, badCrc: Boolean = false, short: Boolean = false) {
            var d = hex.unhex()
            if (crc || badCrc) {
                var c = Crc.A.of(d)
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
            }
            t += duration
        }
    }

    private fun verdict(tape: Tape, id: String): Verdict {
        val m = CaptureModel()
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
}
