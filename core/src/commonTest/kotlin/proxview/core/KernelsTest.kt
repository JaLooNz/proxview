package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.apdu.Apdu
import proxview.core.apdu.ApduDecoder
import proxview.core.apdu.ApduText
import proxview.core.live.CaptureModel
import proxview.core.trace.CardType
import proxview.core.trace.unhex

/** The same tag says other things to other kernels. All numbers are made up. */
class KernelsTest {
    private val aids = mapOf(
        0 to "D2760000850101", 2 to "A0000000041010", 3 to "A0000000031010", 4 to "A00000002501", 5 to "A0000000651010", 6 to "A0000001523010", 7 to "A000000333010101",
    )

    private fun ApduDecoder.next(hex: String, response: Boolean = false): ApduText = decode(Apdu(CardType.A, response, hex.unhex(), 0, 1, 1..1, false))
    private fun String.size() = (length / 2).toString(16).padStart(2, '0').uppercase()

    /** A list, with its length in one byte or two */
    private fun tlv(tag: String, v: String) = tag + (if (v.length >= 256) "81" else "") + v.size() + v

    /** With the length of its data */
    private fun command(header: String, data: String) = header + data.size() + data + "00"

    private fun selected(kernel: Int, show: Boolean = false, answer: String = "8401AA") = ApduDecoder(show).apply {
        val aid = aids.getValue(kernel)
        next(command("00A40400", aid))
        next(tlv("6F", answer) + "9000", true)
    }

    private fun ApduDecoder.record(objects: String) = run {
        next("00B2010C00")
        next(tlv("70", objects) + "9000", true)
    }

    private fun lines(kernel: Int, objects: String) = selected(kernel).record(objects).details.map { it.trim() }
    private fun has(kernel: Int, objects: String, vararg lines: String) = lines(kernel, objects).let { d -> for (l in lines) assertTrue(l in d, "$l not in $d") }

    @Test
    fun sameTagOtherKernel() {
        has(2, "9F5D03010008", "9F5D Application capabilities: 01 00 08", "Data storage version 1", "Envelopes of 32 bytes, 9F78 of 64")
        has(3, "9F5D06000000001234", "9F5D Available offline spending amount: 00 00 00 00 12 34, 1234 of the smallest unit")
        has(2, "9F6E0707020000303100", "9F6E Third party data: 07 02 00 00 30 31 00", "Country: Singapore", "Device type: 01")
        has(2, "9F6E0507028000AB", "Identifier: 8000", "Of the third party: AB")
        has(5, "9F6E0401060000", "Smartphone", "Emulated by the host of the device")
        has(6, "9F71028040", "9F71 Card processing requirements: 80 40", "Online PIN required", "Online if data authentication fails")
        has(4, "9F7103010302", "9F71 Mobile verification results: 01 03 02", "Verified on the cardholder's device", "Successful")
        has(5, "9F5001" + "30", "9F50 Cardholder verification status: 30", "Verified on the cardholder's device")
        has(3, "9F690701112233448000", "Random number of the card: 11 22 33 44", "Card transaction qualifiers: 80 00", "Online PIN required")
        has(7, "9F6C021000", "Stop if data authentication fails and there are contacts")
        has(3, "9F6C021000", "Contacts if data authentication fails")
    }

    @Test
    fun profileAndResults() {
        has(2, "82023981", "EMV mode", "Relay resistance")
        has(3, "82022040", "Dynamic data authentication", "Mobile phone")
        has(4, "82020020", "Emulated by the host of the device")
        has(2, "95050000000006", "Relay resistance time exceeded", "Relay resistance performed")
        has(3, "95050000000004", "Key for elliptic curves missing")
        has(5, "95050000000004", "Key of the certification authority missing")
        has(0, "9F0E050010000000", "Service not allowed")
        assertTrue(lines(2, "95050000000006").none { "elliptic" in it || "Recovering" in it })
    }

    @Test
    fun book3() {
        has(0, "9F0702FFC0", "At cash machines", "Cashback abroad")
        has(0, "9F3303E0F9C8" + "9F350122", "Enciphered PIN to the card, elliptic curves", "Static data authentication", "9F35 Terminal type: 22, merchant, attended, offline with online")
        has(0, "9F330300040C", "Biometry, online", "Extended data authentication")
        has(0, "9F4005F000B0A001", "Cash", "Function keys", "Display for the attendant", "ISO/IEC 8859-1")
        has(0, "8A025931", "8A Authorisation response code: 59 31, \"Y1\", offline approved")
        has(0, "870181" + "5F570130" + "9F110102", "87 Application priority: 81, priority 1, the cardholder has to confirm it", "5F57 Account type: 30, credit", "9F11 Issuer code table index: 02, ISO/IEC 8859-2")
        has(0, "9F0A050001" + "02AABB", "Identifier 0001: AA BB")
    }

    @Test
    fun biometry() {
        val header = tlv("A1", "810108" + "820109")
        val group = tlv("BF4A", "020101" + tlv("7F60", header))
        has(0, tlv("9F31", group), "9F31 Biometric templates of the card", "02 Number of templates: 01", "A1 Biometric header", "81 Biometric type: 08", "82 Biometric subtype: 09")
        has(0, "BF4C04DF510103", "DF51 Finger: 03")
    }

    @Test
    fun commonCoreDefinitions() {
        val iad = "0FA501" + "A834003200" + "0102030405060708" + "0F" + "00".repeat(15)
        val d = selected(0)
        d.next("80AE800002112200")
        val ac = d.next(tlv("77", "9F270180" + tlv("9F10", iad)) + "9000", true).details.map { it.trim() }
        for (l in listOf("Second cryptogram not asked for", "First cryptogram: ARQC", "PIN tries left: 3", "PIN wrong", "Script commands done: 3", "Was to go online")) assertTrue(l in ac, "$l not in $ac")
        val external = d.next("0082000008" + "A1A2A3A4" + "03900000").details.map { it.trim() }
        for (l in listOf("Cryptogram of the issuer: A1 A2 A3 A4", "Issuer approves online", "Set the PIN tries to 3", "Offline counters stay")) assertTrue(l in external, "$l not in $external")
        assertTrue("The card does not trust the answer of the issuer" in d.next("6300", true).details)
    }

    /** Not every reader says what it is: kernel 8 is told by the directory, or by data that only it has. */
    @Test
    fun kernel8() {
        val d = ApduDecoder()
        d.next("00A404000E325041592E5359532E444446303100")
        val entry = tlv("61", "4F07A0000000031010" + "9F2A0108")
        d.next(tlv("6F", tlv("A5", tlv("BF0C", entry))) + "9000", true)
        assertTrue("Read by EMV kernel 8" in d.next("00A4040007A000000003101000").details)
        d.next(tlv("6F", "8407A0000000031010") + "9000", true)
        d.next("80A8000002830000")
        val gpo = d.next(tlv("77", "82020109" + tlv("8C", "9F0206" + "9F3704") + "9F8103020102") + "9000", true).details.map { it.trim() }
        for (l in listOf("Local authentication", "Can work offline", "Relay resistance", "9F8103 Card key data: 01 02", "9F37 Unpredictable number, 4 bytes")) assertTrue(l in gpo, "$l not in $gpo")
        val ac = d.next(command("80AE8080", "000000000100" + "11223344")).details
        assertTrue("P2 80: more commands follow" in ac && "  9F37 Unpredictable number: 11 22 33 44" in ac, "$ac")
        val answer = d.next(tlv("77", "9F270180" + "9F81020103" + "9F81080221" + "21" + tlv("9F8106", "9F36020007")) + "9000", true).details.map { it.trim() }
        for (l in listOf("Verified on the cardholder's device", "Begin again", "With contacts", "Message: try again", "9F36 Transaction counter: 00 07, 7")) assertTrue(l in answer, "$l not in $answer")
        d.next("84320000039F811100")
        assertTrue("MAC: 11 22 33 44 55 66 77 88" in d.next("AABBCC" + "1122334455667788" + "9000", true).details)

        // the directory was not in the capture
        has(3, "9F2C0702000000800000", "9F2C Card qualifier: 02 00 00 00 80 00 00", "Notices when the field is off")
    }

    /** What stands behind the values of PDOL and CDOL1: updates of the data storage. */
    @Test
    fun dataStorage() {
        val pdol = tlv("A5", tlv("9F38", "9F3704"))
        val k3 = selected(3, answer = pdol)
        val gpo = k3.next(command("80E00000", "830411223344" + tlv("BF60", "DF110105" + "DF1201AA"))).details.map { it.trim() }
        assertTrue("9F37 Unpredictable number: 11 22 33 44" in gpo && "DF11 Record 1, offset: 05" in gpo && "DF12 Record 1, new data: AA" in gpo, "$gpo")
        assertTrue("For kernel 3: the reader is to use another interface" in k3.next("6984", true).details)

        val k6 = selected(6, answer = pdol)
        val data = k6.next(command("80D00400", "830411223344" + tlv("BF10", tlv("DF3F", "A1A2A3A40002"))))
        assertEquals("DATA GET PROCESSING OPTIONS", data.title)
        val lines = data.details.map { it.trim() }
        assertTrue("P1 04: the update stays after a TC" in lines && "9F37 Unpredictable number: 11 22 33 44" in lines && "Container A1A2A3A4: transient, 0 bytes" in lines, "$lines")
        assertEquals("RESUME GET PROCESSING OPTIONS", k6.next("80D1840000").title)
        k6.next("00B203AC00")
        assertEquals("Data container 3: 50 01 41", k6.next("03035001419000", true).details.last())

        val k2 = selected(2)
        k2.record(tlv("8C", "9F3704") + tlv("9F5B", "9F5C08" + "DF6002"))
        val ac = k2.next(command("80AE8000", "11223344" + "0102030405060708" + "AABB")).details
        assertTrue("  9F5C Data storage: operator asked for: 01 02 03 04 05 06 07 08" in ac && "  DF60 Data storage: input of the card: AA BB" in ac, "$ac")
    }

    @Test
    fun log() {
        val d = selected(0, answer = tlv("BF0C", "9F4D020B0A"))
        d.next("80CA9F4F00")
        d.next(tlv("9F4F", "9A03" + "9F0206" + "9C01") + "9000", true)
        d.next("00B2015C00")
        val entry = d.next("261225" + "000000001234" + "00" + "9000", true).details.map { it.trim() }
        assertTrue("9A Transaction date: 26 12 25, 2026-12-25" in entry && "9C Transaction type: 00, purchase" in entry, "$entry")
    }

    @Test
    fun privateDataIsHidden() {
        val pan = "4111111111111111"
        val secrets = listOf(0 to tlv("9F0B", "4A414E4520444F45"), 0 to tlv("9F20", "1234567890"), 0 to tlv("5F53", "4445383931323334"), 2 to tlv("9F5E", pan), 4 to tlv("9F5B", "31323334"), 3 to tlv("D2", "00" + pan + "FFFF0030120001A0"))
        for ((kernel, object1) in secrets) {
            val t = selected(kernel).record(object1)
            assertTrue(t.details.any { it.endsWith("(hidden)") } && t.hidden.size == 1, "$object1 in ${t.details}")
            assertTrue(selected(kernel, true).record(object1).let { r -> r.hidden.isEmpty() && r.details.none { "(hidden)" in it } })
        }
        // nor in the bytes of a command
        val d = selected(0)
        d.record(tlv("8C", "5A08" + "9C01"))
        val ac = d.next(command("80AE8000", pan + "00")).details
        assertTrue(ac.none { "41 11 11" in it } && "Data, 9 bytes: ** ** ** ** ** ** ** ** 00" in ac, "$ac")
    }

    /** Kernels 3 and 7 have no cryptogram information data: the decision is in the issuer application data. */
    @Test
    fun decisionWithoutInformation() {
        has(3, "9F100706011203A00000", "The card decided: ARQC, online approval asked for")
        for ((aid, expected) in listOf("A0000000031010" to "Online approval asked for", "A0000000041010" to "")) {
            val s = Session()
            s.open(0)
            s.reader("E080")
            s.card("0578809002")
            s.reader("02" + command("00A40400", aid))
            s.card("02" + tlv("6F", tlv("84", aid)) + "9000")
            s.reader("0380A8000002830000")
            s.card("03" + tlv("77", tlv("9F26", "1122334455667788") + tlv("9F10", "06011203A00000")) + "9000")
            assertEquals(expected, CaptureModel().also { it.add(s.out) }.visits.single().decision)
        }
    }

    /** Whatever a card sends: it is told or left alone, and nothing breaks. */
    @Test
    fun anyValue() {
        val tags = (0x40..0xFF).filter { it and 0x1F != 0x1F } + (0x5F01..0x5F7F) + (0x9F01..0x9F7F) + (0xDF01..0xDF7F) + (0xBF01..0xBF7F) + (0x9F8101..0x9F8130)
        for (kernel in aids.keys) {
            val d = selected(kernel)
            for (tag in tags) for (n in listOf(0, 1, 2, 3, 5, 6, 7, 8, 10, 16, 29, 32)) for (b in listOf("00", "0F", "83", "FF")) {
                d.next("00B2010C00")
                val value = b.repeat(n)
                val hex = tag.toString(16).uppercase().let { if (it.length % 2 == 1) "0$it" else it }
                assertTrue(d.next(hex + value.size() + value + "9000", true).title.startsWith("9000 OK"))
            }
        }
    }
}
