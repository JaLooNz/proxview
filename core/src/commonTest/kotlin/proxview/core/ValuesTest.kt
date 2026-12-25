package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.apdu.Apdu
import proxview.core.apdu.ApduDecoder
import proxview.core.live.CaptureModel
import proxview.core.live.FieldChange
import proxview.core.live.Sieve
import proxview.core.log.Export
import proxview.core.log.ExportFormat
import proxview.core.log.FieldFile
import proxview.core.trace.CardType
import proxview.core.trace.unhex

class ValuesTest {
    private fun ApduDecoder.next(hex: String, response: Boolean) = decode(Apdu(CardType.A, response, hex.unhex(), 0, 1, 1..1, false)).details
    private fun answer(hex: String) = ApduDecoder().run {
        next("00B2010C00", false)
        val n = (hex.length / 2).toString(16).padStart(2, '0')
        next("70$n$hex" + "9000", true).map { it.trim() }
    }

    private fun has(hex: String, vararg lines: String) = answer(hex).let { a -> for (l in lines) assertTrue(l in a, "$l not in $a") }

    @Test
    fun values() {
        has("5F2403301231", "5F24 Expiration date: 30 12 31, 2030-12-31")
        has("9F0206000000001234", "9F02 Amount, authorised: 00 00 00 00 12 34, 1234 of the smallest unit")
        has("9F2701809F36020102", "9F27 Cryptogram information data: 80, ARQC, online approval asked for", "9F36 Transaction counter: 01 02, 258")
        has("9408" + "08010100" + "10010501", "File 1, record 1", "File 2, records 1 to 5, 1 of them signed")
        has("82023981", "Dynamic data authentication", "Cardholder verification", "Terminal risk management", "Combined data authentication", "EMV mode, kernel 2", "Relay resistance, kernel 2")
        has("8E0E000003E80000000042034106" + "1F00", "X is 1000", "Online PIN, if the terminal can do it, else the next", "Plaintext PIN to the card, if under X, else the next", "None needed")
        has("9F34031E0302", "Signature, if the terminal can do it", "Successful")
        has("95058000008000", "No offline data authentication", "Over the floor limit")
        has("9F6C020080", "Verified on the cardholder's device")
        // of another length, no digits: only the bytes
        assertEquals(listOf("9A"), answer("9A03AABBCC").filter { it.startsWith("9A") }.map { it.take(2) })
        assertTrue(answer("9A03AABBCC").none { "20AA" in it })
        assertTrue(answer("820139").none { "authentication" in it })
        assertTrue(answer("8E020000").none { "X is" in it })
    }

    @Test
    fun withoutTags() {
        val d = ApduDecoder()
        d.next("80A8000002830000", false)
        val gpo = d.next("800A" + "2000" + "0801010010010501" + "9000", true)
        assertTrue("    File 2, records 1 to 5, 1 of them signed" in gpo && gpo.any { it.startsWith("82 ") }, "$gpo")
        d.next("80AE8000021122" + "00", false)
        val ac = d.next("800E" + "80" + "0005" + "1122334455667788" + "A0A1A2" + "9000", true)
        assertTrue(ac.any { it.endsWith("ARQC, online approval asked for") } && ac.any { it.endsWith("00 05, 5") } && ac.any { it.startsWith("9F10") && it.endsWith("A0 A1 A2") }, "$ac")

        val s = Session()
        s.open(0)
        s.reader("E080")
        s.card("0578809002")
        s.reader("0280AE400002112200")
        s.card("02800B4000051122334455667788" + "9000")
        assertEquals("Approved offline", CaptureModel().also { it.add(s.out) }.visits.single().decision)
    }

    @Test
    fun textHasCardsAndField() {
        val s = Session()
        s.open(100_000)
        s.reader("E080", 100)                   // too early
        s.card("0578809002")
        val field = listOf(FieldChange(0, false, 5), FieldChange(50, true, 500), FieldChange(s.t + 13_560L, false, 5))
        val t = Export.convert(s.out, ExportFormat.TEXT, "x", field).decodeToString()
        assertTrue("Card A without a number at" in t && "RF field off, was on" in t && "! " in t, t)
        assertTrue("! " !in Export.convert(s.out, ExportFormat.TEXT, "x", exact = false).decodeToString())
    }

    @Test
    fun fieldOfAPart() {
        val w = 0x100000000L
        val c = listOf(FieldChange(5, true, 9), FieldChange(w + 10, false, 1), FieldChange(w + 20, true, 8), FieldChange(w + 90, false, 1), FieldChange(w + 200, true, 8))
        assertEquals(listOf(FieldChange(50, true, 8), FieldChange(90, false, 1)), FieldFile.part(c, w + 50, w + 150))
        assertEquals(5, FieldFile.part(c, 7, null).size)
    }

    @Test
    fun sieve() {
        val s = Sieve<Int>({ it }) { it % 2 == 0 }
        val l = (1..1000).toMutableList()
        assertEquals(500, s.of(l).size)
        l += 1001..1010
        assertEquals(505, s.of(l).size)
        assertEquals(1010, s.looked)
        // it lost its beginning, or is another one
        l.subList(0, 100).clear()
        assertEquals(l.filter { it % 2 == 0 }, s.of(l))
        assertEquals(listOf(2, 4), s.of(listOf(2, 3, 4)))
        assertEquals(emptyList(), s.of(emptyList()))
        assertEquals(listOf(2), s.of(listOf(2)))
    }
}
