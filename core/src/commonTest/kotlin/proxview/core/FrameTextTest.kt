package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.live.CaptureModel
import proxview.core.live.Row

class FrameTextTest {
    private fun rows(s: Session) = CaptureModel().also { it.add(s.out) }.rows.filterIsInstance<Row.FrameRow>().map { it.text }

    @Test
    fun activationAndBlocks() {
        val s = Session()
        s.poll("52", 0)
        s.frame(true, "4400", 1236, crc = false)
        s.frame(false, "9320", 9000, crc = false)
        s.frame(true, "88041122BF", 1236, crc = false)
        s.reader("937088041122BF")
        s.card("04")
        s.reader("95701122334444")
        s.card("20")
        s.reader("E080")
        s.card("0578809002")
        s.reader("13" + "00D600000411")
        s.card("A2")
        s.reader("02" + "223344")
        s.card("F207")
        s.reader("F207")
        s.card("026A82")
        s.reader("C2")
        val t = rows(s)
        assertEquals(
            listOf(
                "WUPA", "ATQA", "ANTICOLLISION level 1", "ANTICOLLISION response", "SELECT level 1", "SAK", "SELECT level 2", "SAK", "RATS", "ATS",
                "I-block 1: UPDATE BINARY, part", "R(ACK) 0", "I-block 0: UPDATE BINARY offset 0", "S(WTX) 7", "S(WTX) 7",
                "I-block 0: 6A82 File or application not found", "S(DESELECT)",
            ),
            t.map { it.title },
        )
        assertTrue("UID of 7 bytes" in t[1].details)
        assertTrue(t[12].details.any { it.startsWith("P1 P2 00 00: offset 0") }, "${t[12].details}")
        assertTrue("UID begins with 041122" in t[3].details)
        assertTrue("The UID goes on at the next level" in t[5].details)
        assertTrue(t[7].details.any { "takes RATS" in it })
        assertTrue("The reader takes frames of 256 bytes" in t[8].details)
        // T0 78: 256 bytes, TA 80, TB 90: FWI 9
        assertEquals(listOf("The card takes frames of 256 bytes", "To the reader 106 kbit/s, to the card 106 kbit/s", "The same bit rate both ways only", "Answers within 154.65 ms (FWI 9)", "CID yes, NAD no"), t[9].details)
    }

    @Test
    fun memoryCards() {
        val s = Session()
        s.open(0)
        s.reader("3004")
        s.reader("6004")
        s.reader("3005")
        assertEquals(listOf("READ 4", "AUTH with key A, block 4", ""), rows(s).drop(2).map { it.title })
    }

    @Test
    fun anythingCanCome() {
        val r = kotlin.random.Random(2)
        repeat(300) {
            val s = Session()
            s.open(0)
            repeat(20) { s.frame(r.nextBoolean(), r.nextBytes(r.nextInt(1, 20)).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }, 9000, crc = r.nextInt(4) > 0) }
            rows(s)
        }
        // every command code alone and with a few bytes, as a command and as an answer to one
        for (c in 0..255) for (n in 0..14) for (first in listOf("E080", "9370010203040", "D0110052")) {
            val s = Session()
            s.open(0)
            s.reader(if (first.length % 2 == 0) first else first + "4")
            val hex = c.toString(16).padStart(2, '0') + "00".repeat(n)
            s.card(hex)
            s.reader(hex)
            rows(s)
        }
    }
}
