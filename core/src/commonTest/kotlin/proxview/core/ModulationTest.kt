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
        val rows = CaptureModel().also { it.add(s.out) }.rows.filterIsInstance<Row.FrameRow>()
        assertEquals(
            listOf("ASK 100% 106k", "OOK 106k", "ASK 100% 106k", "OOK 106k", "ASK 100% 106k", "OOK 106k", "ASK 100% 212k", "BPSK 424k", "ASK 100% 106k", "OOK 106k"),
            rows.map { it.modulation.short },
        )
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
        assertEquals("ASK 10% 212k", r.next(frame(CardType.B, false, "I-block", "0200A404000000")).short)
        assertEquals("Type B, card: BPSK on the 847.5 kHz subcarrier, NRZ-L, 424 kbit/s", r.next(frame(CardType.B, true, "I-block", "0290000000")).long)
    }

    @Test
    fun felica() {
        val r = ModulationRules()
        val d = "B24D0600FFFF01000000"
        assertEquals("ASK 10% 212k", r.next(frame(CardType.F, false, "POLLING", d, 128L * 64)).short)
        assertEquals("Load modulation 424k", r.next(frame(CardType.F, true, "POLLING RES", d, 128L * 32)).short)
        assertEquals("FeliCa (NFC-F, \"type C\"), card: Load modulation without a subcarrier, Manchester", Modulation(CardType.F, true, null).long)
    }
}
