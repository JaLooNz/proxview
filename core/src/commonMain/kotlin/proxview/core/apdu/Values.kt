package proxview.core.apdu

import proxview.core.trace.hex

import proxview.core.trace.u8

/** What is in the values of EMV, bit by bit where they have bits. */
internal object Values {
    /** Behind the bytes, on the same line. Empty if there is nothing to add */
    fun short(tag: Int, d: ByteArray): String = when (tag) {
        0x5F24, 0x5F25, 0x9A -> if (d.size == 3 && digits(d)) "20" + d.hex("-") else ""
        0x9F21 -> if (d.size == 3 && digits(d)) d.hex(":") else ""
        0x9F02, 0x9F03 -> if (d.size == 6 && digits(d)) d.hex("").trimStart('0').ifEmpty { "0" } + " of the smallest unit" else ""
        0x5F2A, 0x9F42 -> if (d.size == 2) CURRENCIES[d.u16be()] ?: "" else ""
        0x9F1A, 0x5F28 -> if (d.size == 2) COUNTRIES[d.u16be()] ?: "" else ""
        0x9F36, 0x9F13 -> if (d.size == 2) d.u16be().toString() else ""
        0x9F17 -> if (d.size == 1) d.u8(0).toString() else ""
        0x9C -> if (d.size == 1) TRANSACTIONS[d.u8(0)] ?: "" else ""
        0x9F27 -> if (d.size == 1) CRYPTOGRAMS[d.u8(0) ushr 6] else ""
        0x8A -> if (d.size == 2 && d.all { it in 0x20..0x7E }) "\"${d.decodeToString()}\"" else ""
        else -> ""
    }

    /** Lines below it */
    fun lines(tag: Int, d: ByteArray): List<String> = when (tag) {
        0x94 -> files(d)
        0x8E -> methods(d)
        0x9F34 -> if (d.size == 3) listOf(method(d.u8(0), d.u8(1)), listOf("Result unknown", "Failed", "Successful").getOrElse(d.u8(2)) { "" }).filter { it.isNotEmpty() } else emptyList()
        else -> BITS[tag]?.let { bytes ->
            if (d.size != bytes.size) emptyList() else bytes.flatMapIndexed { i, names -> names.filter { d.u8(i) and it.first != 0 }.map { it.second } }
        } ?: emptyList()
    }

    private fun digits(d: ByteArray) = d.all { it.toInt() and 15 < 10 && it.toInt() and 0xF0 < 0xA0 }
    private fun ByteArray.u16be() = u8(0) shl 8 or u8(1)

    /** Application file locator */
    private fun files(d: ByteArray): List<String> {
        if (d.isEmpty() || d.size % 4 != 0) return emptyList()
        return (d.indices step 4).map { i ->
            val signed = d.u8(i + 3)
            val range = if (d.u8(i + 1) == d.u8(i + 2)) "record ${d.u8(i + 1)}" else "records ${d.u8(i + 1)} to ${d.u8(i + 2)}"
            "File ${d.u8(i) ushr 3}, $range" + if (signed > 0) ", $signed of them signed" else ""
        }
    }

    /** Cardholder verification: the amounts X and Y, then the rules in their order */
    private fun methods(d: ByteArray): List<String> {
        if (d.size < 10 || d.size % 2 != 0) return emptyList()
        fun amount(at: Int) = (0..3).fold(0L) { a, i -> a shl 8 or d.u8(at + i).toLong() }
        val out = ArrayList<String>()
        if (amount(0) != 0L) out += "X is ${amount(0)}"
        if (amount(4) != 0L) out += "Y is ${amount(4)}"
        for (i in 8 until d.size step 2) out += method(d.u8(i), d.u8(i + 1)) + if (d.u8(i) and 0x40 != 0) ", else the next" else ""
        return out
    }

    private fun method(code: Int, condition: Int): String {
        val what = METHODS[code and 0x3F] ?: "Method ${byteArrayOf(code.toByte()).hex()}"
        val whenever = CONDITIONS[condition] ?: "condition ${byteArrayOf(condition.toByte()).hex()}"
        return if (condition == 0) what else "$what, $whenever"
    }

    val CRYPTOGRAMS = listOf("AAC, declined", "TC, approved offline", "ARQC, online approval asked for", "reserved")
    private val TRANSACTIONS = mapOf(0x00 to "purchase", 0x01 to "cash", 0x09 to "purchase with cashback", 0x20 to "refund")

    private val METHODS = mapOf(
        0x00 to "Fail", 0x01 to "Plaintext PIN to the card", 0x02 to "Online PIN", 0x03 to "Plaintext PIN to the card and signature",
        0x04 to "Enciphered PIN to the card", 0x05 to "Enciphered PIN to the card and signature",
        0x06 to "Face, by the card", 0x07 to "Face, online", 0x08 to "Finger, by the card", 0x09 to "Finger, online", 0x0A to "Palm, by the card",
        0x0B to "Palm, online", 0x0C to "Iris, by the card", 0x0D to "Iris, online", 0x0E to "Voice, by the card", 0x0F to "Voice, online", 0x1E to "Signature", 0x1F to "None needed",
        0x3F to "None done",
    )
    private val CONDITIONS = mapOf(
        1 to "if unattended cash", 2 to "if neither unattended nor manual cash nor cashback", 3 to "if the terminal can do it", 4 to "if manual cash",
        5 to "if cashback", 6 to "if under X", 7 to "if over X", 8 to "if under Y", 9 to "if over Y",
    )

    private val CURRENCIES = mapOf(
        0x0036 to "AUD", 0x0124 to "CAD", 0x0156 to "CNY", 0x0344 to "HKD", 0x0356 to "INR", 0x0360 to "IDR", 0x0392 to "JPY", 0x0410 to "KRW",
        0x0458 to "MYR", 0x0554 to "NZD", 0x0608 to "PHP", 0x0702 to "SGD", 0x0752 to "SEK", 0x0756 to "CHF", 0x0764 to "THB", 0x0826 to "GBP",
        0x0840 to "USD", 0x0901 to "TWD", 0x0978 to "EUR", 0x0986 to "BRL",
    )
    private val COUNTRIES = mapOf(
        0x0036 to "Australia", 0x0124 to "Canada", 0x0156 to "China", 0x0250 to "France", 0x0276 to "Germany", 0x0344 to "Hong Kong", 0x0356 to "India",
        0x0360 to "Indonesia", 0x0380 to "Italy", 0x0392 to "Japan", 0x0410 to "Korea", 0x0458 to "Malaysia", 0x0528 to "Netherlands",
        0x0554 to "New Zealand", 0x0608 to "Philippines", 0x0702 to "Singapore", 0x0724 to "Spain", 0x0752 to "Sweden", 0x0756 to "Switzerland",
        0x0764 to "Thailand", 0x0826 to "United Kingdom", 0x0840 to "United States",
    )

    /** For each byte the bits that have a meaning */
    private val BITS: Map<Int, List<List<Pair<Int, String>>>> = mapOf(
        // application interchange profile
        0x82 to listOf(
            listOf(
                0x80 to "Extended data authentication", 0x40 to "Static data authentication", 0x20 to "Dynamic data authentication", 0x10 to "Cardholder verification",
                0x08 to "Terminal risk management", 0x04 to "Issuer authentication", 0x01 to "Combined data authentication",
            ),
            listOf(0x80 to "EMV mode, kernel 2", 0x01 to "Relay resistance, kernel 2"),
        ),
        // terminal verification results
        0x95 to listOf(
            listOf(
                0x80 to "No offline data authentication", 0x40 to "Static data authentication failed", 0x20 to "Card data missing",
                0x10 to "Card is on the exception list", 0x08 to "Dynamic data authentication failed", 0x04 to "Combined data authentication failed",
                0x02 to "Static data authentication chosen", 0x01 to "Extended data authentication chosen",
            ),
            listOf(
                0x80 to "Card and terminal have other versions", 0x40 to "Application expired", 0x20 to "Application not yet effective",
                0x10 to "Service not allowed", 0x08 to "New card",
                0x02 to "Biometric verification successful", 0x01 to "Biometric template not supported",
            ),
            listOf(
                0x80 to "Cardholder verification not successful", 0x40 to "Unknown verification method", 0x20 to "Too many PIN tries",
                0x10 to "PIN pad missing or broken", 0x08 to "PIN not entered", 0x04 to "Online PIN entered",
                0x02 to "Biometric device not working", 0x01 to "Biometric verification skipped",
            ),
            listOf(
                0x80 to "Over the floor limit", 0x40 to "Over the lower offline limit", 0x20 to "Over the upper offline limit",
                0x10 to "Taken at random for online", 0x08 to "Merchant wants it online",
                0x04 to "Too many biometric tries", 0x02 to "Biometric type not supported", 0x01 to "Extended data authentication failed",
            ),
            listOf(
                0x80 to "Default TDOL used", 0x40 to "Issuer authentication failed", 0x20 to "Script failed before the last cryptogram",
                0x10 to "Script failed after the last cryptogram", 0x08 to "Relay resistance threshold exceeded", 0x04 to "Relay resistance time exceeded, or key for elliptic curves missing", 0x02 to "Recovering a key failed",
            ),
        ),
        // transaction status information
        0x9B to listOf(
            listOf(
                0x80 to "Offline data authentication done", 0x40 to "Cardholder verification done", 0x20 to "Card risk management done",
                0x10 to "Issuer authentication done", 0x08 to "Terminal risk management done", 0x04 to "Script done",
            ),
            emptyList(),
        ),
        // terminal capabilities
        0x9F33 to listOf(
            listOf(0x80 to "Manual entry", 0x40 to "Magnetic stripe", 0x20 to "Contacts"),
            listOf(0x80 to "Plaintext PIN to the card", 0x40 to "Online PIN", 0x20 to "Signature", 0x10 to "Enciphered PIN to the card", 0x08 to "No verification"),
            listOf(0x80 to "Static data authentication", 0x40 to "Dynamic data authentication", 0x20 to "Keeps cards", 0x08 to "Combined data authentication"),
        ),
        // terminal transaction qualifiers, kernel 3
        0x9F66 to listOf(
            listOf(
                0x80 to "Magnetic stripe mode", 0x20 to "EMV mode", 0x10 to "EMV with contacts", 0x08 to "Offline only", 0x04 to "Online PIN",
                0x02 to "Signature", 0x01 to "Offline data authentication for online",
            ),
            listOf(0x80 to "Online cryptogram required", 0x40 to "Cardholder verification required", 0x20 to "Offline PIN with contacts"),
            listOf(0x80 to "Issuer updates", 0x40 to "Verification on the cardholder's device"),
            emptyList(),
        ),
        // card transaction qualifiers, kernel 3
        0x9F6C to listOf(
            listOf(
                0x80 to "Online PIN required", 0x40 to "Signature required", 0x20 to "Online if data authentication fails",
                0x10 to "Contacts if data authentication fails", 0x08 to "Online if expired", 0x04 to "Contacts for cash", 0x02 to "Contacts for cashback",
            ),
            listOf(0x80 to "Verified on the cardholder's device", 0x40 to "Issuer updates"),
        ),
    )
}
