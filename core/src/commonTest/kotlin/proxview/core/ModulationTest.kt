package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import proxview.core.live.CaptureModel
import proxview.core.live.Row
import proxview.core.trace.CardType
import proxview.core.trace.CrcState
import proxview.core.trace.Frame
import proxview.core.trace.Modulation
import proxview.core.trace.ModulationRules
import proxview.core.trace.unhex

class ModulationTest {
    @Test
    fun ratesOfTypeA() {
        val s = Session()
        s.open(0)
        s.reader("E080")
        s.card("0578809002")
        s.reader("D01109")                       // 212 kbit/s to the card, 424 back
        s.card("D0")
        s.reader("0200A40400")
        s.card("029000")
        s.open(9000)
        val model = CaptureModel().also { it.add(s.out) }
        assertEquals(4, model.rateChanges.size)
        val rows = model.rows.filterIsInstance<Row.FrameRow>()
        assertEquals(
            listOf("ASK 100% 106k", "OOK 106k", "ASK 100% 106k", "OOK 106k", "ASK 100% 106k", "OOK 106k", "ASK 100% 106k \u2192 212k", "BPSK 106k \u2192 424k", "ASK 100% 212k \u2192 106k", "OOK 424k \u2192 106k"),
            rows.map { it.modulation.short },
        )
        assertEquals("Bit rate changes: card from 106 to 424 kbit/s", rows[7].modulation.longChange)
        assertEquals("Type A, reader: ASK 100%, Modified Miller, 106 kbit/s", rows[0].modulation.long)
        assertEquals("Type A, card: OOK on the 847.5 kHz subcarrier, Manchester, 106 kbit/s", rows[1].modulation.long)
    }

    private fun frame(type: CardType, response: Boolean, name: String, hex: String, length: Long = 9000) =
        Frame(1, type, response, name, hex.unhex(), 0, CrcState.OK, 0, length, IntArray(0))

    @Test
    fun typeB() {
        val r = ModulationRules()
        assertEquals("ASK 10% 106k", r.next(frame(CardType.B, false, "REQB", "0500080000")).short)
        assertEquals("BPSK 106k", r.next(frame(CardType.B, true, "ATQB", "50112233440000000000718100")).short)
        assertEquals("ASK 10% 106k", r.next(frame(CardType.B, false, "ATTRIB", "1D11223344009801000000")).short)
        assertEquals("BPSK 106k", r.next(frame(CardType.B, true, "ATTRIB response", "000000")).short)
        assertEquals("ASK 10% 106k \u2192 212k", r.next(frame(CardType.B, false, "I-block", "0200A404000000")).short)
        assertEquals("Type B, card: BPSK on the 847.5 kHz subcarrier, NRZ-L, 424 kbit/s", r.next(frame(CardType.B, true, "I-block", "0290000000")).long)
    }

    /** An unanswered poll brings the rate back: it is listed, those after it are counted. */
    @Test
    fun unansweredPollEndsIt() {
        val s = Session()
        s.open(0)
        s.reader("E080")
        s.card("0578809002")
        s.reader("D01105")
        s.card("D0")
        s.reader("0200A40400")
        repeat(3) { s.poll("52", 9000) }
        val m = CaptureModel().also { it.add(s.out); it.finish() }
        assertEquals("212k \u2192 106k", (m.rows[7] as Row.FrameRow).modulation.shortChange)
        assertEquals(2, (m.rows[8] as Row.PollRow).count)
    }

    /** The capture began after the agreement, or missed it. */
    @Test
    fun lengthTellsTheRate() {
        fun long(n: Int, shift: Int) = (n * 9 + 1) * 128L shr shift
        val r = ModulationRules()
        val hex = "0200A4040000112233445566"
        assertEquals("ASK 100% 424k", r.next(frame(CardType.A, false, "I-block", hex, long(12, 2))).short)
        // a card's frame has 40 etu more
        assertEquals("BPSK 848k", r.next(frame(CardType.A, true, "I-block", hex + hex, long(24, 3) + 640)).short)
        // too short to tell: as before
        assertEquals("ASK 100% 424k", r.next(frame(CardType.A, false, "R(ACK)", "A20000", 999)).short)
        // no more bits for the length: it says nothing
        assertEquals("ASK 100% 424k", r.next(frame(CardType.A, false, "I-block", "00".repeat(100), (100 * 9 + 1) * 128L)).short)
        // times that are estimates
        assertEquals("ASK 10% 106k", ModulationRules(exact = false).next(frame(CardType.B, false, "I-block", hex, 3000)).short)
        // pauses between the characters of type B
        val b = ModulationRules()
        assertEquals("ASK 10% 212k", b.next(frame(CardType.B, false, "I-block", hex, (12 * 10 + 22) * 64L)).short)
        assertEquals("ASK 10% 212k", b.next(frame(CardType.B, false, "I-block", hex, (12 * 16 + 22) * 64L)).short)
    }

    @Test
    fun felica() {
        val r = ModulationRules()
        val d = "B24D0600FFFF01000000"
        assertEquals("ASK 10% 212k", r.next(frame(CardType.F, false, "POLLING", d, 128L * 64)).short)
        assertEquals("Load mod. 424k", r.next(frame(CardType.F, true, "POLLING RES", d, 128L * 32)).short)
        assertEquals("FeliCa (NFC-F, \"type C\"), card: load modulation without a subcarrier, Manchester", Modulation(CardType.F, true, null).long)
    }
}
