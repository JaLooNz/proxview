package proxview.core.apdu

import proxview.core.trace.hex
import proxview.core.trace.u8

/**
 * What an APDU says: one line for lists, and lines with details. `hidden`: bytes with a card number or a name that are
 * not to be shown.
 */
class ApduText(val title: String, val details: List<String>, val error: Boolean = false, val hidden: List<IntRange> = emptyList())

/**
 * Commands with their parameters (see Command), status words, the TLV objects in them and the values that a card asks for. A response is read with its command, so give it
 * them in order. Card numbers in the text are masked unless `showCardNumbers`; the frames themselves are left alone.
 */
class ApduDecoder(var showCardNumbers: Boolean = false) {
    private var command: Command? = null
    private val lists = HashMap<Int, List<Pair<Int, Int>>>()
    private var cryptograms = 0

    /** The contactless kernel that reads the application: by its name, by what the directory asks for, or by data that only one of them has */
    private var kernel = 0
    private val asked = HashMap<String, Int>()

    /** The card follows the common core definitions; where it keeps its log */
    private var common = false
    private var log = 0
    private val hidden = ArrayList<IntRange>()

    fun decode(a: Apdu): ApduText {
        hidden.clear()
        val t = when {
            a.native >= 0 && a.data.isNotEmpty() -> {
                command = null
                if (a.response) Native.response(a.native, a.data) else Native.command(a.data)
            }
            a.response -> response(a.data)
            else -> command(a.data)
        }
        return if (hidden.isEmpty()) t else ApduText(t.title, t.details, t.error, hidden.toList())
    }

    private fun command(d: ByteArray): ApduText {
        command = null
        if (d.size < 4) return ApduText("Command, ${d.size} bytes", listOf(d.hex()))
        val body = body(d)
        val at = if (d.size > 7 && d.u8(4) == 0) 7 else 5
        val c = Command(d, body, kernel)
        command = c
        val ins = d.u8(1)
        val details = ArrayList<String>()
        details += "CLA ${d.hex("", 0, 1)}  INS ${d.hex("", 1, 2)}  P1 ${d.hex("", 2, 3)}  P2 ${d.hex("", 3, 4)}"
        details += c.details
        var title = c.title
        if (c.name == "SELECT") {
            lists.clear()
            cryptograms = 0
            common = false
            log = 0
            kernel = 0
            if (d.u8(2) == 4 && body.isNotEmpty() && !c.secure) {
                title += " " + aid(body)
                kernel = kernelOf(body)
                if (kernel != 0) details += "Read by EMV kernel $kernel"
            }
        }
        if (body.isNotEmpty()) {
            // a PIN is as private as a card number
            val pin = c.name in PASSWORDS && !c.secure && !showCardNumbers
            if (pin) hidden += at until at + body.size
            val place = details.size
            if (!pin && c.name != "SELECT" && !list(c, body, at, details)) tree(body, details, at, c.objects)
            details.add(place, "Data, ${body.size} bytes: " + if (pin) "(hidden)" else bytes(body, at))
        }
        if (c.name == "GENERATE AC") cryptograms++
        return ApduText(title, details)
    }

    /** The names of the directory can be shorter than the one that the card is asked for */
    private fun kernelOf(aid: ByteArray): Int {
        val name = aid.hex("")
        return asked.entries.filter { name.startsWith(it.key) }.maxByOrNull { it.key.length }?.value ?: Kernels.of(aid)
    }

    /** The bytes, without those that are not to be shown. `at`: where they begin in the frame */
    private fun bytes(d: ByteArray, at: Int): String =
        if (hidden.isEmpty()) d.hex() else d.indices.joinToString(" ") { i -> if (hidden.any { at + i in it }) "**" else d.hex("", i, i + 1) }

    /** The values that the card asked for in one of its lists: they stand one after the other, without tags. */
    private fun list(c: Command, body: ByteArray, at: Int, out: MutableList<String>): Boolean {
        if (c.secure) return false
        val tag = when (c.name) {
            "GET PROCESSING OPTIONS", "EXTENDED GET PROCESSING OPTIONS", "DATA GET PROCESSING OPTIONS" -> 0x9F38
            "GENERATE AC" -> if (cryptograms == 0) 0x8C else 0x8D
            "INTERNAL AUTHENTICATE" -> 0x9F49
            "COMPUTE CRYPTOGRAPHIC CHECKSUM" -> 0x9F69
            "RECOVER AC" -> 0x9F51
            "EXTERNAL AUTHENTICATE" -> {
                // the answer of the issuer, with a payment under way
                if (body.size !in 8..16 || cryptograms == 0) return false
                show(Tlv(0x91, body, emptyList(), 0), "", out, at)
                return true
            }
            else -> return false
        }
        val list = lists[tag] ?: return false
        var p = 0
        var end = body.size
        var rest = emptyList<Tlv>()
        if (tag == 0x9F38) {
            val objects = Tlv.parse(body) ?: return false
            val t = objects.first().takeIf { it.tag == 0x83 } ?: return false
            p = t.offset
            end = p + t.value.size
            // an update of the data storage, or data for the log
            rest = objects.drop(1)
        }
        // data of the storage can stand behind it
        val total = list.sumOf { it.second }
        if (total == 0 || end - p < total || (tag != 0x8C && end - p != total)) return false
        out += "As the card asked for (${name(tag)}):"
        p = values(list, body, p, end, out, at)
        // kernel 2: the last one can be longer or shorter than the card asked for
        if (p < end) lists[0x9F5B]?.takeIf { kernel == 2 && it.isNotEmpty() && it.dropLast(1).sumOf { o -> o.second } < end - p }?.let {
            out += "For the data storage (${name(0x9F5B)}):"
            p = values(it.dropLast(1) + (it.last().first to end - p - it.dropLast(1).sumOf { o -> o.second }), body, p, end, out, at)
        }
        if (p < end) out += "  Further data: ${body.hex(from = p, to = end)}"
        add(rest, "", out, at)
        return true
    }

    /** One after the other from `at`. Returns the place behind them */
    private fun values(list: List<Pair<Int, Int>>, d: ByteArray, at: Int, end: Int, out: MutableList<String>, base: Int): Int {
        var p = at
        for ((t, n) in list) {
            if (p + n > end) break
            show(Tlv(t, d.copyOfRange(p, p + n), emptyList(), p), "  ", out, base)
            p += n
        }
        return p
    }

    private fun name(tag: Int) = TagNames.of(tag, kernel)

    private fun keepLists(objects: List<Tlv>) {
        for (t in objects) {
            if (t.tag in TagNames.KERNEL_8) kernel = 8
            if (t.tag == 0x9F10) common = Values.common(t.value)
            if (t.tag == 0x9F4D && t.value.size == 2) log = t.value.u8(0)
            if (t.tag == 0x61) {
                val id = t.children.firstOrNull { it.tag == 0x9F2A }?.let { Kernels.asked(it.value) } ?: 0
                val aid = t.children.firstOrNull { it.tag == 0x4F }?.value
                if (id != 0 && aid != null && aid.size >= 5) asked[aid.hex("")] = id
            }
            if (t.tag in LISTS) objectList(t.value)?.let { lists[t.tag] = it }
            keepLists(t.children)
        }
    }

    /** The data field, short or extended length. */
    private fun body(d: ByteArray): ByteArray {
        if (d.size <= 5) return ByteArray(0)
        val lc = d.u8(4)
        if (lc != 0) return d.copyOfRange(5, minOf(5 + lc, d.size))
        if (d.size <= 7) return ByteArray(0)
        return d.copyOfRange(7, minOf(7 + (d.u8(5) shl 8 or d.u8(6)), d.size))
    }

    private fun response(d: ByteArray): ApduText {
        val c = command
        command = null
        if (d.size < 2) return ApduText("Response, ${d.size} bytes", listOf(d.hex()))
        val sw = d.u8(d.size - 2) shl 8 or d.u8(d.size - 1)
        // SW1 is 6X or 9X: a card with answers of its own
        if (d.u8(d.size - 2) ushr 4 !in setOf(6, 9)) return ApduText("Response without a status, ${d.size} bytes", listOf(d.hex()))
        val body = d.copyOfRange(0, d.size - 2)
        val (text, ok) = status(sw)
        val details = ArrayList<String>()
        if (body.isNotEmpty()) {
            if (c?.secure != true) Tlv.parse(body)?.let(::keepLists)
            if (c == null || !answer(c, body, details)) if (!tree(body, details, 0, c?.objects == true)) details += "Data, ${body.size} bytes: ${body.hex()}"
        }
        if (c != null) meaning(c, sw).let { if (it.isNotEmpty()) details += it }
        if (c != null) details.add(0, "Answer to ${c.title}")
        val size = if (body.isEmpty()) "" else ", ${body.size} bytes"
        return ApduText("${d.hex("", d.size - 2)} $text$size", details, !ok)
    }

    /** What a status says for this command */
    private fun meaning(c: Command, sw: Int): String = when (c.name) {
        "GET PROCESSING OPTIONS", "EXTENDED GET PROCESSING OPTIONS", "DATA GET PROCESSING OPTIONS", "RESUME GET PROCESSING OPTIONS" ->
            Kernels.refusal(kernel, sw).let { if (it.isEmpty()) "" else "For kernel $kernel: $it" }
        "SELECT" -> if (sw == 0x6283) "The application is blocked" else if (sw == 0x6A81) "The card is blocked, or does not know this command" else ""
        "EXTERNAL AUTHENTICATE" -> if (sw == 0x6300 && cryptograms > 0) "The card does not trust the answer of the issuer" else ""
        else -> ""
    }

    /** Answers without tags, or with one around all of it. */
    private fun answer(c: Command, d: ByteArray, out: MutableList<String>): Boolean {
        fun part(name: String, from: Int, to: Int) { out += "$name: ${d.hex(from = from, to = to)}" }
        when (c.name) {
            "INITIALIZE UPDATE" -> {
                if (d.size < 28) return false
                part("Key diversification data", 0, 10)
                val scp = d.u8(11)
                out += "Key version ${d.u8(10)}, secure channel protocol SCP${scp.toString(16).padStart(2, '0').uppercase()}"
                if (scp == 3 && (d.size == 29 || d.size == 32)) {
                    part("Options of the protocol", 12, 13)
                    part("Random number of the card", 13, 21)
                    part("Cryptogram of the card", 21, 29)
                    if (d.size == 32) part("Sequence counter", 29, 32)
                } else if (scp == 2 && d.size == 28) {
                    part("Sequence counter", 12, 14)
                    part("Random number of the card", 14, 20)
                    part("Cryptogram of the card", 20, 28)
                } else if (scp == 1 && d.size == 28) {
                    part("Random number of the card", 12, 20)
                    part("Cryptogram of the card", 20, 28)
                } else {
                    part("Data", 12, d.size)
                }
            }
            "EXCHANGE RELAY RESISTANCE DATA" -> {
                if (d.size != 12 || d.u8(0) != 0x80 || d.u8(1) != 10) return false
                fun time(at: Int) = (d.u8(at) shl 8 or d.u8(at + 1)).let { "${it / 10}.${it % 10} ms" }
                part("Random number of the card", 2, 6)
                out += "Takes ${time(6)} at least, ${time(8)} at most, ${time(10)} to send"
            }
            // the format without tags: the values one after the other
            "GENERATE AC" -> {
                val t = Tlv.parse(d)?.singleOrNull()?.takeIf { it.tag == 0x80 && it.value.size >= 11 } ?: return false
                val v = t.value
                show(Tlv(0x9F27, v.copyOfRange(0, 1), emptyList(), 2), "", out)
                show(Tlv(0x9F36, v.copyOfRange(1, 3), emptyList(), 3), "", out)
                show(Tlv(0x9F26, v.copyOfRange(3, 11), emptyList(), 5), "", out)
                if (v.size > 11) show(Tlv(0x9F10, v.copyOfRange(11, v.size), emptyList(), 13), "", out)
            }
            "GET PROCESSING OPTIONS", "EXTENDED GET PROCESSING OPTIONS", "DATA GET PROCESSING OPTIONS", "RESUME GET PROCESSING OPTIONS" -> {
                val t = Tlv.parse(d)?.singleOrNull()?.takeIf { it.tag == 0x80 && it.value.size >= 6 && it.value.size % 4 == 2 } ?: return false
                show(Tlv(0x82, t.value.copyOfRange(0, 2), emptyList(), 2), "", out)
                show(Tlv(0x94, t.value.copyOfRange(2, t.value.size), emptyList(), 4), "", out)
            }
            "INTERNAL AUTHENTICATE" -> {
                val t = Tlv.parse(d)?.singleOrNull()?.takeIf { it.tag == 0x80 } ?: return false
                show(Tlv(0x9F4B, t.value, emptyList(), t.offset), "", out)
            }
            "READ DATA" -> {
                if (!c.secure || d.size <= 8) return false
                part("Encrypted data envelope", 0, d.size - 8)
                part("MAC", d.size - 8, d.size)
            }
            "WRITE DATA" -> {
                if (!c.secure || d.size != 8) return false
                part("MAC of the data envelope", 0, 8)
            }
            "READ RECORD" -> {
                val list = lists[0x9F4F]
                if (log != 0 && c.file == log && list != null && list.sumOf { it.second } == d.size) {
                    out += "Entry of the log:"
                    values(list, d, 0, d.size, out, 0)
                } else if (kernel == 6 && c.file > 10 && d.size >= 2 && d.u8(0) == c.record && d.u8(1) == d.size - 2) {
                    // the number of the record is the tag
                    out += "Data container ${c.record}: ${if (d.size == 2) "empty" else d.hex(from = 2)}"
                } else {
                    return false
                }
            }
            else -> return false
        }
        return true
    }

    private fun tree(d: ByteArray, out: MutableList<String>, base: Int = 0, secure: Boolean = false): Boolean {
        val objects = Tlv.parse(d, 0, base) ?: return false
        // random bytes are TLV now and then
        if (!secure && objects.none { it.name.isNotEmpty() }) return false
        if (secure) {
            for (t in objects) out += "${t.tagHex} ${SECURE[t.tag] ?: "Object"}: ${t.value.hex()}"
            return true
        }
        add(objects, "", out, 0)
        return true
    }

    /** `scope`: the template around them, where it gives tags a meaning of its own */
    private fun add(list: List<Tlv>, indent: String, out: MutableList<String>, base: Int, scope: Int = 0) {
        for (t in list) {
            val children = t.children.ifEmpty { if (t.tag in NESTED) Tlv.parse(t.value, 0, t.offset).orEmpty() else emptyList() }
            if (children.isNotEmpty()) {
                out += indent + label(t, scope)
                // a biometric header is one only in its template
                add(children, "$indent  ", out, base, if (t.tag == 0xA1 && scope != 0x7F60) 0 else t.tag)
            } else {
                show(t, indent, out, base, scope)
            }
        }
    }

    private fun label(t: Tlv, scope: Int) = t.name(kernel, scope).let { if (it.isEmpty()) t.tagHex else "${t.tagHex} $it" }

    private fun show(t: Tlv, indent: String, out: MutableList<String>, base: Int = 0, scope: Int = 0) {
        // in a biometric header the tags of EMV mean something else
        val plain = scope == 0xA1
        val more = if (plain) "" else Values.short(t.tag, t.value, kernel)
        out += "$indent${label(t, scope)}: ${if (plain) t.value.hex() else value(t)}" + if (more.isEmpty()) "" else ", $more"
        if (!plain) for (l in Values.lines(t.tag, t.value, kernel, common)) out += "$indent    $l"
        val at = base + t.offset
        if (!plain && !showCardNumbers && private(t.tag) && t.value.isNotEmpty()) hidden += at until at + t.value.size
    }

    private fun private(tag: Int) = tag in PRIVATE || PRIVATE_OF_KERNEL[kernel]?.contains(tag) == true

    private fun value(t: Tlv): String = when (t.tag) {
        0x5A -> number(t.value.hex("").trimEnd('F'))
        0x57, 0x9F6B -> t.value.hex("").let { if (showCardNumbers) it else mask(it) }
        0x56, 0x5F20, 0x9F0B, 0x9F1F, 0x5F53 -> if (showCardNumbers) text(t.value) ?: t.value.hex() else "(hidden)"
        0x50, 0x5F2D, 0x9F12, 0x9F4E, 0x5F50, 0x5F54, 0x5F55, 0x5F56, 0x9F24, 0x9F16, 0x9F1C, 0x9F1E -> text(t.value) ?: t.value.hex()
        0x4F, 0x84, 0x9F06 -> aid(t.value)
        else -> if (private(t.tag) && !showCardNumbers) "(hidden)" else t.value.hex()
    }

    private fun number(s: String) = if (showCardNumbers || s.length < 12) s else s.take(6) + "*".repeat(s.length - 10) + s.takeLast(4)

    // number, separator D, expiration date, and data that repeats parts of it
    private fun mask(s: String): String {
        val i = s.indexOf('D')
        return if (i < 0) "*".repeat(s.length) else number(s.take(i)) + "D" + "*".repeat(s.length - i - 1)
    }

    private fun aid(d: ByteArray): String {
        val t = text(d)
        return if (t != null && d.size >= 5) "${d.hex("")} \"$t\"" else d.hex("")
    }

    private fun text(d: ByteArray): String? =
        if (d.isNotEmpty() && d.all { it in 0x20..0x7E }) d.decodeToString() else null

    private fun status(sw: Int): Pair<String, Boolean> = when {
        sw == 0x9000 -> "OK" to true
        sw ushr 8 == 0x61 -> "OK, ${sw and 0xFF} more bytes" to true
        sw ushr 8 == 0x91 -> (if (sw == 0x9100) "OK" else if (sw == 0x91AF) "OK, more to come" else Native.FILE_STATUS[sw and 0xFF] ?: "Status of a native command") to (sw == 0x9100 || sw == 0x91AF)
        sw ushr 8 == 0x6C -> "Wrong length, right is ${sw and 0xFF}" to false
        sw and 0xFFF0 == 0x63C0 -> "Verification failed, ${sw and 0xF} tries left" to false
        else -> (STATUS[sw] ?: STATUS_CLASS[sw ushr 8] ?: "Unknown status") to false
    }

    companion object {
        /** The command that begins like this, null if that cannot be told yet. */
        fun commandName(d: ByteArray): String? = if (d.size < 2) null else Command(d, ByteArray(0)).name

        /** Card number, the tracks and what is left of them, the names, the bank account, a PIN */
        private val PRIVATE = setOf(0x5A, 0x57, 0x56, 0x9F6B, 0x5F20, 0x9F0B, 0x9F1F, 0x9F20, 0x5F53, 0x99)

        /** The data storages have the card number in them, and kernel 4 the number of a member */
        private val PRIVATE_OF_KERNEL = mapOf(2 to setOf(0x9F5E), 3 to setOf(0xD2), 4 to setOf(0x9F5B))

        /** Objects in an object that does not say so in its tag */
        private val NESTED = setOf(0x9F31, 0x9F8106)

        private val PASSWORDS = setOf(
            "VERIFY", "CHANGE REFERENCE DATA", "RESET RETRY COUNTER", "ENABLE VERIFICATION REQUIREMENT", "DISABLE VERIFICATION REQUIREMENT",
        )

        /** Lists of objects that the card wants to have */
        private val LISTS = setOf(0x9F38, 0x8C, 0x8D, 0x9F49, 0x9F69, 0x9F51, 0x9F4F, 0x9F5B)

        /** Secure messaging, the tags have other meanings there */
        private val SECURE = mapOf(
            0x80 to "Plain value", 0x81 to "Plain value", 0x85 to "Encrypted data", 0x86 to "Encrypted data", 0x87 to "Encrypted data", 0x89 to "Command header",
            0x8E to "MAC", 0x96 to "Length expected", 0x97 to "Length expected", 0x99 to "Status", 0xB3 to "Plain value",
        )
        private val STATUS = mapOf(
            0x6283 to "Selected file is deactivated", 0x6300 to "Verification failed", 0x6581 to "Memory failure",
            0x6700 to "Wrong length", 0x6881 to "Logical channel not supported", 0x6882 to "Secure messaging not supported",
            0x6800 to "Chaining of commands failed", 0x6883 to "Last command of a chain expected", 0x6884 to "Chaining of commands not supported",
            0x6982 to "Security status not satisfied", 0x6983 to "Authentication method blocked",
            0x6984 to "Reference data not usable", 0x6985 to "Conditions of use not satisfied", 0x6986 to "Command not allowed",
            0x6987 to "Secure messaging objects missing", 0x6988 to "Secure messaging objects wrong",
            0x6A80 to "Wrong data", 0x6A81 to "Function not supported", 0x6A82 to "File or application not found",
            0x6A83 to "Record not found", 0x6A84 to "Not enough memory", 0x6A86 to "Wrong P1 P2",
            0x6A88 to "Referenced data not found", 0x6B00 to "Wrong offset", 0x6D00 to "Instruction not supported",
            0x6E00 to "Class not supported", 0x6F00 to "Unknown error",
        )
        private val STATUS_CLASS = mapOf(
            0x62 to "Warning, nothing changed", 0x63 to "Warning, memory changed", 0x64 to "Error, nothing changed",
            0x65 to "Error, memory changed", 0x66 to "Security error", 0x68 to "Function in CLA not supported",
            0x69 to "Command not allowed", 0x6A to "Wrong parameters",
        )
    }
}
