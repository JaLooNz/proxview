package proxview.core.apdu

import proxview.core.trace.hex
import proxview.core.trace.u8

/** What is in the values of EMV, bit by bit where they have bits. `kernel`: that reads the card, 0 if it is not known. */
internal object Values {
    /** Behind the bytes, on the same line. Empty if there is nothing to add */
    fun short(tag: Int, d: ByteArray, kernel: Int = 0): String = when (tag) {
        0x5F24, 0x5F25, 0x9A -> if (d.size == 3 && digits(d)) "20" + d.hex("-") else ""
        0x9F21 -> if (d.size == 3 && digits(d)) d.hex(":") else ""
        0x9F02, 0x9F03 -> amount(d)
        0x81, 0x9F04, 0x9F1B, 0x9F3A -> if (d.size == 4) "${d.fold(0L) { a, x -> a shl 8 or (x.toLong() and 0xFF) }} of the smallest unit" else ""
        0x9F5D -> if (kernel == 2) "" else amount(d)
        0x9F5F -> if (kernel == 5) amount(d) else ""
        0xD1 -> if (kernel == 6) amount(d) else ""
        0x5F2A, 0x9F42, 0x9F3C -> if (d.size == 2) CURRENCIES[d.u16be()] ?: "" else ""
        0x9F3B -> if (d.isNotEmpty() && d.size % 2 == 0) (d.indices step 2).mapNotNull { CURRENCIES[d.u8(it) shl 8 or d.u8(it + 1)] }.joinToString(", ") else ""
        0x5F36, 0x9F44, 0x9F3D -> if (d.size == 1 && d.u8(0) < 10) "${d.u8(0)} decimals" else ""
        0x9F1A, 0x5F28 -> if (d.size == 2) COUNTRIES[d.u16be()] ?: "" else ""
        0x9F36, 0x9F13 -> if (d.size == 2) d.u16be().toString() else ""
        0x9F17, 0x9F14, 0x9F23 -> if (d.size == 1) d.u8(0).toString() else ""
        0x9C -> if (d.size == 1) TRANSACTIONS[d.u8(0)] ?: "" else ""
        0x9F27 -> if (d.size == 1) CRYPTOGRAMS[d.u8(0) ushr 6] else ""
        0x8A -> if (d.size == 2 && d.all { it in 0x20..0x7E }) d.decodeToString().let { "\"$it\"" + (ANSWERS[it]?.let { a -> ", $a" } ?: "") } else ""
        0x5F57 -> if (d.size == 1) mapOf(0x00 to "default", 0x10 to "savings", 0x20 to "cheque or debit", 0x30 to "credit")[d.u8(0)] ?: "" else ""
        0x87 -> if (d.size == 1) listOf(if (d.u8(0) and 15 == 0) "no priority" else "priority ${d.u8(0) and 15}", if (d.u8(0) and 0x80 != 0) "the cardholder has to confirm it" else "").filter { it.isNotEmpty() }.joinToString(", ") else ""
        0x88 -> if (d.size == 1 && d.u8(0) in 1..30) "file ${d.u8(0)}" else ""
        0x9F11 -> if (d.size == 1 && d.u8(0) in 1..16) "ISO/IEC 8859-${d.u8(0)}" else ""
        0x9F2A -> Kernels.asked(d).let { if (it == 0) "" else "kernel $it" }
        0x9F4D -> if (d.size == 2) "file ${d.u8(0)}, ${d.u8(1)} records at most" else ""
        0x9F35 -> if (d.size == 1) terminal(d.u8(0), kernel) else ""
        0x9F60 -> if (kernel == 5 && d.size == 1) listOf("no update expected", "keep the card in the field", "present the card again").getOrElse(d.u8(0)) { "" } else ""
        0x9F810C -> if (d.size == 2) d.u16be().let { "${it / 10}.${it % 10} ms" } else ""
        else -> ""
    }

    /** Lines below it. `ccd`: the card follows the common core definitions */
    fun lines(tag: Int, d: ByteArray, kernel: Int = 0, ccd: Boolean = false): List<String> = when (tag) {
        0x94 -> files(d)
        0x8E -> methods(d)
        0x9F34 -> if (d.size == 3) listOf(method(d.u8(0), d.u8(1)), listOf("Result unknown", "Failed", "Successful").getOrElse(d.u8(2)) { "" }).filter { it.isNotEmpty() } else emptyList()
        0x9F38, 0x8C, 0x8D, 0x97, 0x9F49, 0x9F4F -> asked(d, kernel)
        0x9F4A, 0x9F810A -> tagList(d)?.map { label(it, kernel) } ?: emptyList()
        0x9F0A -> registered(d)
        0x9F10 -> issuerData(d, kernel)
        0x91 -> issuerAnswer(d, kernel, ccd)
        else -> ofKernel(tag, d, kernel)
    } + bits(tag, d, kernel)

    private fun ofKernel(tag: Int, d: ByteArray, kernel: Int): List<String> = when (kernel) {
        2 -> when (tag) {
            0x9F5B, 0x9F51, 0x9F69 -> asked(d, kernel)
            0x9F6E -> thirdParty(d)
            else -> emptyList()
        }
        3 -> when (tag) {
            0x9F5B -> if (d.size == 1 || d.size % 5 == 0) d.indices.step(5).map { script(d, it) } else emptyList()
            0x9F69 -> authentication(d, kernel)
            0xD2 -> directory3(d)
            else -> emptyList()
        }
        5 -> if (tag == 0x9F7C) partner5(d) else emptyList()
        6 -> when (tag) {
            0x9F53 -> if (d.size == 8) listOf("${d.u8(0) and 7} scripts", "Transaction profile ${d.u8(5) and 15}") else emptyList()
            0xDF3B -> if (d.size >= 3) listOf("Data storage in file ${d.u8(1) ushr 3}, ${d.u8(2)} containers") else emptyList()
            0xDF3D -> directory6(d)
            0xDF3F -> container6(d)
            else -> emptyList()
        }
        7 -> when (tag) {
            0x9F69 -> authentication(d, kernel)
            0x9F7C -> partner7(d)
            else -> emptyList()
        }
        8 -> if (tag == 0x9F2C && d.size == 7 || tag == 0x9F2B && d.size == 8) listOf("Version ${d.u8(0)}") else emptyList()
        else -> emptyList()
    }

    /** The bits that are set, and the fields of several bits */
    private fun bits(tag: Int, d: ByteArray, kernel: Int): List<String> {
        val bytes = ValueBits.of(tag, kernel) ?: return emptyList()
        if (d.size != bytes.size) return emptyList()
        return bytes.flatMapIndexed { i, names ->
            val b = d.u8(i)
            names.filter { (key, _) -> if (key > 0xFF) b and (key ushr 8) == key and 0xFF else b and key != 0 }.map { it.second }
        }
    }

    private fun label(tag: Int, kernel: Int) = Tlv(tag, ByteArray(0), emptyList(), 0).let { t -> (t.tagHex + " " + t.name(kernel, 0)).trim() }

    /** A list of objects that the card wants to have */
    private fun asked(d: ByteArray, kernel: Int) = objectList(d)?.map { (t, n) -> "${label(t, kernel)}, $n bytes" } ?: emptyList()

    private fun amount(d: ByteArray) = if (d.size == 6 && digits(d)) d.hex("").trimStart('0').ifEmpty { "0" } + " of the smallest unit" else ""

    private fun ByteArray.number(from: Int, to: Int) = (from until to).fold(0L) { a, i -> a shl 8 or u8(i).toLong() }

    private fun terminal(v: Int, kernel: Int): String {
        // kernel 4 can add bits of the reader to it
        val t = if (kernel == 4 && v and 0xC0 != 0) v and 0x37 else v
        val who = listOf("financial institution", "merchant", "cardholder").getOrNull((t ushr 4) - 1) ?: return ""
        val how = listOf("online only", "offline with online", "offline only").getOrNull(((t and 7) - 1) % 3)?.takeIf { t and 15 in 1..6 } ?: return ""
        return "$who, ${if (t and 15 <= 3) "attended" else "unattended"}, $how"
    }

    /** Identifier, length, value: what was registered with EMVCo */
    private fun registered(d: ByteArray): List<String> {
        val out = ArrayList<String>()
        var p = 0
        while (p < d.size) {
            if (p + 3 > d.size) return emptyList()
            val n = d.u8(p + 2)
            if (p + 3 + n > d.size) return emptyList()
            out += "Identifier ${d.hex("", p, p + 2)}: ${d.hex(from = p + 3, to = p + 3 + n)}"
            p += 3 + n
        }
        return out
    }

    /** Free for the issuer, but for the common core definitions and the decision for kernels 3 and 7 */
    private fun issuerData(d: ByteArray, kernel: Int): List<String> {
        if (common(d)) return listOf("Common core definitions, cryptogram version ${d.u8(1) and 15}, key derivation ${d.u8(2)}") + commonResults(d) +
            listOf("Counters: ${d.hex(from = 8, to = 16)}", "Of the issuer: ${d.hex(from = 17, to = 32)}")
        val decision = Kernels.decision(kernel, d)
        return if (decision < 0) emptyList() else listOf("The card decided: ${CRYPTOGRAMS[decision]}")
    }

    /** Has the format of the common core definitions */
    fun common(d: ByteArray) = d.size == 32 && d.u8(0) == 0x0F && d.u8(16) == 0x0F && d.u8(1) in 0xA5..0xA6

    private fun commonResults(d: ByteArray): List<String> {
        val v = d.copyOfRange(3, 8)
        return listOf("PIN tries left: ${v.u8(1) ushr 4}", "Script commands done: ${v.u8(3) ushr 4}") +
            ValueBits.COMMON.flatMapIndexed { i, names -> names.filter { (key, _) -> if (key > 0xFF) v.u8(i) and (key ushr 8) == key and 0xFF else v.u8(i) and key != 0 }.map { it.second } }
    }

    private fun issuerAnswer(d: ByteArray, kernel: Int, ccd: Boolean): List<String> = when {
        kernel == 4 && d.size == 10 -> listOf("Cryptogram of the issuer: ${d.hex(from = 0, to = 8)}", "Response code: ${d.hex(from = 8, to = 10)}")
        ccd && d.size in 8..16 -> {
            val update = d.u8(5)
            val counters = listOf("Offline counters stay", "Offline counters to the upper limits", "Offline counters to zero", "Transaction added to the offline counters")
            listOf("Cryptogram of the issuer: ${d.hex(from = 0, to = 4)}", "Status update: ${d.hex(from = 4, to = 8)}") + listOf(
                0x80 to "Issuer approves online", 0x40 to "Block the card", 0x20 to "Block the application", 0x10 to "Set the PIN tries to ${d.u8(4) and 15}",
                0x08 to "Go online next time", 0x04 to "Made by a proxy of the issuer",
            ).filter { update and it.first != 0 }.map { it.second } + counters[update and 3] + if (d.size > 8) listOf("Of the issuer: ${d.hex(from = 8, to = d.size)}") else emptyList()
        }
        else -> emptyList()
    }

    private fun script(d: ByteArray, at: Int): String {
        val result = listOf("not performed", "failed", "successful").getOrElse(d.u8(at) ushr 4) { "result ${d.u8(at) ushr 4}" }
        val n = d.u8(at) and 15
        val which = if (n == 0) "" else if (n == 15) ", command 15 or later" else ", command $n"
        return "Script " + (if (at + 5 <= d.size) d.hex("", at + 1, at + 5) + " " else "") + result + which
    }

    /** Kernels 3 and 7: what the signature of the fast authentication is made with */
    private fun authentication(d: ByteArray, kernel: Int): List<String> {
        if (d.size < 7 || d.u8(0) != 1) return emptyList()
        return listOf("Version 1", "Random number of the card: ${d.hex(from = 1, to = 5)}", "Card transaction qualifiers: ${d.hex(from = 5, to = 7)}") +
            bits(0x9F6C, d.copyOfRange(5, 7), kernel).map { "  $it" }
    }

    private fun thirdParty(d: ByteArray): List<String> {
        if (d.size < 5) return emptyList()
        val country = COUNTRIES[d.u16be()] ?: d.hex("", 0, 2)
        // the first bit of the identifier says that there is no device type
        val typed = d.u8(2) and 0x80 == 0
        if (typed && d.size < 6) return emptyList()
        val rest = if (typed) 6 else 4
        return listOf("Country: $country", "Identifier: ${d.hex("", 2, 4)}") +
            (if (typed) listOf("Device type: ${text(d.copyOfRange(4, 6))}") else emptyList()) +
            if (rest < d.size) listOf("Of the third party: ${d.hex(from = rest, to = d.size)}") else emptyList()
    }

    private fun text(d: ByteArray) = if (d.all { it in 0x20..0x7E }) d.decodeToString() else d.hex("")

    private fun partner5(d: ByteArray): List<String> {
        if (d.size < 3) return emptyList()
        val type = d.u8(0) ushr 4
        val company = d.hex("", 1, 3)
        return when (type) {
            1 -> listOf("Partner in Japan, category ${d.u8(0) and 15}, company $company")
            2 -> listOf("Partner outside of Japan, category ${d.u8(0) and 15}, country $company")
            else -> emptyList()
        } + if (d.size > 3) listOf("Of the partner: ${d.hex(from = 3, to = d.size)}") else emptyList()
    }

    private fun partner7(d: ByteArray): List<String> {
        if (d.size < 6) return emptyList()
        return listOf("Kind ${d.hex("", 0, 1)}, partner ${d.hex("", 4, 6)}") + if (d.size > 6) listOf("Of the partner: ${d.hex(from = 6, to = d.size)}") else emptyList()
    }

    /** The first 16 bytes have the card number, so they are not told here */
    private fun directory3(d: ByteArray): List<String> {
        if (d.size < 16 || (d.size - 16) % 13 != 0) return emptyList()
        val types = listOf("not active", "short term", "long term", "secured")
        return listOf("${d.u8(14)} records in file ${d.u8(15) ushr 3}") + (16 until d.size step 13).map { p ->
            "Record ${d.u8(p)}, operator ${d.hex("", p + 1, p + 5)}: ${types.getOrElse(d.u8(p + 10) and 0x7F) { "reserved" }}" +
                (if (d.u8(p + 10) and 0x80 != 0) ", locked" else "") + ", written ${d.number(p + 11, p + 13)} times"
        }
    }

    private fun directory6(d: ByteArray): List<String> {
        if (d.size < 8 || (d.size - 8) % 10 != 0) return emptyList()
        return listOf("Random number: ${d.hex(from = 0, to = 8)}") + (8 until d.size step 10).map { p ->
            "Container ${d.hex("", p, p + 4)}, record ${d.u8(p + 4)}: ${CONTAINERS[d.u8(p + 5) and 3]}, written ${d.number(p + 6, p + 8)} times"
        }
    }

    private fun container6(d: ByteArray): List<String> {
        if (d.size < 6) return emptyList()
        val type = d.u8(5) and 3
        // a container of an operator has two codes in front of its data
        val at = if (type == 3) 38 else 6
        if (d.size < at) return emptyList()
        return listOf("Container ${d.hex("", 0, 4)}: ${CONTAINERS[type]}, ${d.size - at} bytes")
    }

    private val CONTAINERS = listOf("not in use", "of the issuer", "transient", "of an operator")
    private val ANSWERS = mapOf(
        "Y1" to "offline approved", "Z1" to "offline declined", "Y3" to "could not go online, approved", "Z3" to "could not go online, declined",
    )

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
}
