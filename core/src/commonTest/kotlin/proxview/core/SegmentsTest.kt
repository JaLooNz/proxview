package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.live.CaptureModel
import proxview.core.live.Row
import proxview.core.trace.ApduSegments
import proxview.core.trace.Segment
import proxview.core.trace.hex
import proxview.core.trace.unhex

class SegmentsTest {
    private fun text(d: ByteArray, s: List<Segment>): String {
        // every byte once, in order
        var at = 0
        for (x in s) {
            assertEquals(at, x.from)
            at = x.to
        }
        assertEquals(d.size, at)
        return s.joinToString(" ") { "${it.label}=${d.hex("", it.from, it.to)}" }
    }

    private fun command(hex: String, complete: Boolean = true) = hex.unhex().let { text(it, ApduSegments.of(it, false, complete)) }
    private fun response(hex: String) = hex.unhex().let { text(it, ApduSegments.of(it, true, true)) }

    @Test
    fun commands() {
        assertEquals("CLA=00 INS=A4 P1=04 P2=00", command("00A40400"))
        assertEquals("CLA=00 INS=B0 P1=00 P2=00 Le=10", command("00B0000010"))
        assertEquals("CLA=00 INS=A4 P1=04 P2=00 Lc=02 Data=1122", command("00A40400021122"))
        assertEquals("CLA=00 INS=A4 P1=04 P2=00 Lc=02 Data=1122 Le=00", command("00A4040002112200"))
        assertEquals("CLA=00 INS=B0 P1=00 P2=00 Le=000100", command("00B00000000100"))
        assertEquals("CLA=00 INS=D6 P1=00 P2=00 Lc=000002 Data=1122 Le=0000", command("00D6000000000211220000"))
        // the beginning of a chained one
        assertEquals("CLA=00 INS=D6 P1=00 P2=00 Lc=20 Data=112233", command("00D6000020112233", complete = false))
        // none of ISO/IEC 7816-4
        assertEquals("Payload=6A0102037F0506", command("6A0102037F0506"))
        assertEquals("Payload=5A1122", command("5A1122"))
    }

    @Test
    fun responses() {
        assertEquals("SW1 SW2=9000", response("9000"))
        assertEquals("Data=6F00 SW1 SW2=9000", response("6F009000"))
        assertEquals("Payload=AF01", response("AF01"))
    }

    @Test
    fun frames() {
        val s = Session()
        s.open(0)
        s.frame(false, "9320", 9000, crc = false)
        s.frame(true, "0102030404", 1236, crc = false)
        s.reader("93700102030404")
        s.card("20")
        s.reader("E080")
        s.card("0578809002")
        s.reader("0A0100A40400021122")           // with a CID
        s.card("0A01" + "6F009000")
        s.reader("13" + "00D600000411")          // chained: the data goes on in the next one
        s.card("A2")
        s.reader("02" + "22334400")
        s.card("F207")
        val m = CaptureModel()
        m.add(s.out)
        val got = m.rows.filterIsInstance<Row.FrameRow>().map { text(it.frame.data, it.segments).replace(Regex("CRC=....$"), "CRC") }
        assertEquals("SEL=93 NVB=20", got[2])
        assertEquals("UID=01020304 BCC=04", got[3])
        assertEquals("SEL=93 NVB=70 UID=01020304 BCC=04 CRC", got[4])
        assertEquals("Payload=20 CRC", got[5])
        assertEquals("PCB=0A CID=01 CLA=00 INS=A4 P1=04 P2=00 Lc=02 Data=1122 CRC", got[8])
        assertEquals("PCB=0A CID=01 Data=6F00 SW1 SW2=9000 CRC", got[9])
        assertEquals("PCB=13 CLA=00 INS=D6 P1=00 P2=00 Lc=04 Data=11 CRC", got[10])
        assertEquals("PCB=A2 CRC", got[11])
        assertEquals("PCB=02 Data=223344 Le=00 CRC", got[12])
        assertEquals("PCB=F2 WTXM=07 CRC", got[13])
        assertEquals("CLA=00 INS=D6 P1=00 P2=00 Lc=04 Data=11223344 Le=00", m.apdus[2].let { text(it.apdu.data, it.segments) })
    }

    @Test
    fun gaps() {
        val s = Session()
        s.open(0)
        s.reader("E080", gap = 9000)
        s.card("0578809002", gap = 5000)
        val m = CaptureModel()
        m.add(s.out)
        assertEquals(listOf(null, 1236L, 9000L, 5000L), m.rows.map { (it as Row.FrameRow).gap })
    }

    /** Whatever comes, no byte is left out. */
    @Test
    fun everyByteHasARole() {
        val r = kotlin.random.Random(1)
        repeat(2000) {
            val d = r.nextBytes(r.nextInt(1, 40))
            for (response in listOf(false, true)) for (complete in listOf(false, true)) assertTrue(text(d, ApduSegments.of(d, response, complete)).isNotEmpty())
        }
    }
}
