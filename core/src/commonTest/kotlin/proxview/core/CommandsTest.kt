package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.apdu.Apdu
import proxview.core.apdu.ApduDecoder
import proxview.core.apdu.ApduText
import proxview.core.trace.CardType
import proxview.core.trace.unhex

class CommandsTest {
    private fun ApduDecoder.next(hex: String, response: Boolean = false): ApduText = decode(Apdu(CardType.A, response, hex.unhex(), 0, 1, 1..1, false))
    private fun title(hex: String) = ApduDecoder().next(hex).title
    private fun details(hex: String) = ApduDecoder().next(hex).details.drop(1)
    private fun has(hex: String, vararg lines: String) = details(hex).let { d -> for (l in lines) assertTrue(l in d, "$l not in $d") }

    private fun titles(vararg t: Pair<String, String>) = assertEquals(t.map { it.second }, t.map { title(it.first) })

    @Test
    fun iso() {
        titles(
            "00A40000023F00" to "SELECT 3F00",
            "00A4040C07A0000002471001" to "SELECT A0000002471001",
            "00B0820A10" to "READ BINARY file 2, offset 10",
            "00B1000004540201F400" to "READ BINARY current file, offset 500",
            "00B2010C00" to "READ RECORD 1, file 1",
            "00B2010D00" to "READ RECORD from record 1 to the last, file 1",
            "00B2000200" to "READ RECORD next record",
            "00DD011C0400000001" to "UPDATE RECORD record 1, replace, file 3",
            "00A2001E00" to "SEARCH RECORD enhanced search from current record, file 3",
            "00E2000801AA" to "APPEND RECORD file 1",
            "0020008008241234FFFFFFFFFF" to "VERIFY plaintext PIN",
            "0020000200" to "VERIFY number 2",
            "002C0101" to "RESET RETRY COUNTER number 1",
            "0022C1A40480020102" to "MANAGE SECURITY ENVIRONMENT set authentication",
            "0022F303" to "MANAGE SECURITY ENVIRONMENT restore 3",
            "002A9E9A02112200" to "PERFORM SECURITY OPERATION compute digital signature",
            "002A00BE021122" to "PERFORM SECURITY OPERATION verify certificate",
            "002A8086021122" to "PERFORM SECURITY OPERATION decipher",
            "0070000001" to "MANAGE CHANNEL open",
            "00708002" to "MANAGE CHANNEL close 2",
            "0084000008" to "GET CHALLENGE",
            "00CB3FFF055C035FC10200" to "GET DATA current directory, 5FC102",
            "00CA9F1700" to "GET DATA 9F17 (PIN tries left)",
            "00FE0000" to "TERMINATE CARD USAGE",
            "9060000000" to "GET VERSION (native 60)",
        )
        has("00A4040C07A0000002471001", "P1 04: application by its name (AID)", "P2 0C: first or only one, return nothing")
        has("0022C1A40480020102", "P1 C1: set for signing, deciphering, internal authentication, key agreement; verifying, enciphering, external authentication, key agreement", "P2 A4: template for authentication")
        has("11B0000000", "Class 11: logical channel 1, chained, more follows")
        has("61B0000000", "Class 61: logical channel 5, secure messaging")
        has("00880100", "P1 01: algorithm 01")
    }

    @Test
    fun globalPlatform() {
        titles(
            "8050200008112233445566778800" to "INITIALIZE UPDATE",
            "84823300101122334455667788AABBCCDDEEFF0011" to "EXTERNAL AUTHENTICATE C-MAC, C-DECRYPTION, R-MAC, R-ENCRYPTION",
            "848201001011223344556677881122334455667788" to "EXTERNAL AUTHENTICATE C-MAC",
            "80820100021122" to "EXTERNAL AUTHENTICATE C-MAC",
            "8082010203A6019000" to "MUTUAL AUTHENTICATE SCP11",
            "8088010203A6019000" to "INTERNAL AUTHENTICATE SCP11",
            "802A8190021122" to "PERFORM SECURITY OPERATION certificate, SCP11",
            "80F24002024F0000" to "GET STATUS applications",
            "80F0800F" to "SET STATUS SECURED",
            "80F0408305A000000001" to "SET STATUS LOCKED",
            "80E40080074F05A00000000100" to "DELETE A000000001",
            "80E80003021122" to "LOAD block 3",
            "80E88004021122" to "LOAD block 4, last",
            "80E29001021122" to "STORE DATA block 1, last",
            "80D8018113" to "PUT KEY version 1",
            "80CA00E000" to "GET DATA 00E0 (Key information)",
            "807A1000" to "BEGIN R-MAC SESSION",
        )
        has("80E60C001A05A00000000106A0000000010106A00000000102010002C90000", "P1 0C: for install and for make selectable", "Load file: A000000001", "Module: A00000000101", "Application: A00000000102", "Privileges: 00", "Parameters: C900")
        has("80E2880006010102AABB" + "00", "P1 88: last block, no word on encryption, data groupings (DGI)")
        has("80E2880005010102AABB", "Data grouping 0101, 2 bytes")
        val d = ApduDecoder()
        d.next("8050000008112233445566778800")
        val t = d.next("0001020304050607080930" + "0370" + "1122334455667788" + "AABBCCDDEEFF0011" + "000005" + "9000", response = true).details
        assertTrue("Key version 48, secure channel protocol SCP03" in t, "$t")
        assertTrue("Cryptogram of the card: AA BB CC DD EE FF 00 11" in t && "Sequence counter: 00 00 05" in t)
    }

    @Test
    fun emv() {
        titles(
            "80A8000002830000" to "GET PROCESSING OPTIONS",
            "80A8000008" + "8300BF6003810100" + "00" to "EXTENDED GET PROCESSING OPTIONS",
            "80AE8000021122" + "00" to "GENERATE AC ARQC",
            "80AE5000021122" + "00" to "GENERATE AC TC, CDA",
            "80AE4800021122" + "00" to "GENERATE AC TC, XDA",
            "80AE0000021122" + "00" to "GENERATE AC AAC",
            "802A8E80041122334400" to "COMPUTE CRYPTOGRAPHIC CHECKSUM",
            "80EA0000041122334400" to "EXCHANGE RELAY RESISTANCE DATA",
            "80D000000411223344" + "00" to "RECOVER AC",
            "80DA9F75021122" to "PUT DATA 9F75 (Unprotected data envelope 1)",
            "80CA9F3600" to "GET DATA 9F36 (Transaction counter)",
            "8C1E000004AABBCCDD" to "APPLICATION BLOCK",
            "8416000004AABBCCDD" to "CARD BLOCK",
            "8424000004AABBCCDD" to "PIN CHANGE/UNBLOCK unblock",
            "84320000039F811100" to "READ DATA 9F8111 (Data envelope 1)",
            "84340080021122" to "WRITE DATA",
            "80E0000008" + "8300BF6003810100" + "00" to "EXTENDED GET PROCESSING OPTIONS",
            "80E0010000" to "CREATE FILE",
        )
        has("80AE9000021122" + "00", "P1 90: ARQC, to be approved online, with a CDA signature")
        val d = ApduDecoder()
        d.next("80EA0000041122334400")
        val t = d.next("800A" + "55667788" + "0032" + "0064" + "0018" + "9000", response = true).details
        assertTrue("Takes 5.0 ms at least, 10.0 ms at most, 2.4 ms to send" in t, "$t")
    }

    /** The values of PDOL and CDOL get their names from the lists of the card. */
    @Test
    fun listsOfTheCard() {
        val d = ApduDecoder()
        d.next("00A4040007A000000003101000")
        d.next("6F0BA5099F38069F02069F37049000", response = true)
        val gpo = d.next("80A800000C830A0000000012341122334400").details
        assertTrue("  9F02 Amount, authorised: 00 00 00 00 12 34, 1234 of the smallest unit" in gpo, "$gpo")
        assertTrue("  9F37 Unpredictable number: 11 22 33 44" in gpo)
        d.next("9000", response = true)
        d.next("00B2010C00")
        d.next("70088C045A0895058D009000", response = true)
        val ac = d.next("80AE80000D4111111111111111000000000000")
        assertTrue("  5A Card number: 411111******1111" in ac.details, "${ac.details}")
        assertEquals(5..12, ac.hidden.single())
        // of another length: not of this list
        assertTrue(d.next("80AE800002112200").details.none { it.startsWith("As the card") })
    }

    @Test
    fun secretsAreHidden() {
        val v = "0020008008241234FFFFFFFFFF"
        val t = ApduDecoder().next(v)
        assertTrue(t.details.none { "12 34" in it })
        assertEquals(5..12, t.hidden.single())
        assertTrue(ApduDecoder(true).next(v).details.any { "24 12 34" in it })
    }

    @Test
    fun secureMessaging() {
        has("0CB000000D9701208E08112233445566778800", "Class 0C: secure messaging, header in the MAC", "97 Length expected: 20", "8E MAC: 11 22 33 44 55 66 77 88")
        assertTrue(details("0CA4040C0587030111228E").isNotEmpty())
    }

    @Test
    fun anyHeader() {
        for (cla in listOf(0x00, 0x04, 0x0C, 0x10, 0x20, 0x40, 0x60, 0x80, 0x84, 0x8C, 0x90, 0xC0, 0xE0, 0xFF)) for (ins in 0..255) for (p in 0..255) {
            for (d in listOf(byteArrayOf(cla.toByte(), ins.toByte(), p.toByte(), p.toByte()), byteArrayOf(cla.toByte(), ins.toByte(), p.toByte(), 0x80.toByte(), 3, 1, p.toByte(), 9))) {
                val t = ApduDecoder(true).also { it.decode(Apdu(CardType.B, false, d, 0, 1, 1..1, false)) }
                t.decode(Apdu(CardType.B, true, d, 0, 1, 1..1, false))
            }
        }
        for (n in 2..3) assertTrue(ApduDecoder.commandName(byteArrayOf(0x80.toByte(), 0xE6.toByte(), 2).copyOf(n)) == "INSTALL")
    }
}
