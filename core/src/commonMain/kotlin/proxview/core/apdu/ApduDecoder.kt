package proxview.core.apdu

import proxview.core.trace.hex
import proxview.core.trace.u8

/**
 * What an APDU says: one line for lists, and lines with details. `hidden`: bytes with a card number or a name that are
 * not to be shown.
 */
class ApduText(val title: String, val details: List<String>, val error: Boolean = false, val hidden: List<IntRange> = emptyList())

/**
 * ISO/IEC 7816-4 commands, status words and the TLV objects in them. A response is read with its command, so give it
 * them in order. Card numbers in the text are masked unless `showCardNumbers`; the frames themselves are left alone.
 */
class ApduDecoder(var showCardNumbers: Boolean = false) {
    private var command: ByteArray? = null
    private val hidden = ArrayList<IntRange>()

    fun decode(a: Apdu): ApduText {
        hidden.clear()
        val t = if (a.response) response(a.data) else command(a.data)
        return if (hidden.isEmpty()) t else ApduText(t.title, t.details, t.error, hidden.toList())
    }

    private fun command(d: ByteArray): ApduText {
        command = d
        if (d.size < 4) return ApduText("Command, ${d.size} bytes", listOf(d.hex()))
        val ins = d.u8(1)
        val p1 = d.u8(2)
        val p2 = d.u8(3)
        val body = body(d)
        val details = ArrayList<String>()
        details += "CLA %s  INS %s  P1 %s  P2 %s".fill(d.hex(from = 0, to = 1), d.hex(from = 1, to = 2), d.hex(from = 2, to = 3), d.hex(from = 3, to = 4))
        var title = name(d.u8(0), ins)
        when (ins) {
            0xA4 -> if (body.isNotEmpty()) title += " " + (if (p1 == 4) aid(body) else body.hex(""))
            0xB0, 0xD6 -> title += if (p1 and 0x80 != 0) " file ${p1 and 0x1F}, offset $p2" else " offset ${p1 shl 8 or p2}"
            0xB2, 0xDC -> title += " $p1, file ${p2 ushr 3}"
            0xCA, 0xCB -> title += " " + d.hex("", 2, 4) + TagNames.of(p1 shl 8 or p2).let { if (it.isEmpty()) "" else " ($it)" }
        }
        if (body.isNotEmpty()) {
            details += "Data, ${body.size} bytes: ${body.hex()}"
            if (ins != 0xA4) tree(body, details, if (d.u8(4) == 0) 7 else 5)
        }
        return ApduText(title, details)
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
        val body = d.copyOfRange(0, d.size - 2)
        val (text, ok) = status(sw)
        val details = ArrayList<String>()
        if (body.isNotEmpty()) {
            if (!tree(body, details)) details += "Data, ${body.size} bytes: ${body.hex()}"
        }
        if (c != null && c.size >= 4) details.add(0, "Answer to ${name(c.u8(0), c.u8(1))}")
        val size = if (body.isEmpty()) "" else ", ${body.size} bytes"
        return ApduText("${d.hex("", d.size - 2)} $text$size", details, !ok)
    }

    private fun tree(d: ByteArray, out: MutableList<String>, base: Int = 0): Boolean {
        val objects = Tlv.parse(d, 0, base) ?: return false
        // random bytes are TLV now and then
        if (objects.none { it.name.isNotEmpty() }) return false
        fun add(list: List<Tlv>, indent: String) {
            for (t in list) {
                val label = if (t.name.isEmpty()) t.tagHex else "${t.tagHex} ${t.name}"
                if (t.children.isNotEmpty()) {
                    out += "$indent$label"
                    add(t.children, "$indent  ")
                } else {
                    out += "$indent$label: ${value(t)}"
                    if (!showCardNumbers && t.tag in PRIVATE && t.value.isNotEmpty()) hidden += t.offset until t.offset + t.value.size
                }
            }
        }
        add(objects, "")
        return true
    }

    private fun value(t: Tlv): String = when (t.tag) {
        0x5A -> number(t.value.hex("").trimEnd('F'))
        0x57, 0x9F6B -> t.value.hex("").let { if (showCardNumbers) it else mask(it) }
        0x56, 0x5F20 -> if (showCardNumbers) text(t.value) ?: t.value.hex() else "(hidden)"
        0x50, 0x5F2D, 0x9F12, 0x9F4E -> text(t.value) ?: t.value.hex()
        0x4F, 0x84, 0x9F06 -> aid(t.value)
        else -> t.value.hex()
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
        sw ushr 8 == 0x91 -> (if (sw == 0x9100) "OK" else if (sw == 0x91AF) "OK, more to come" else "Status of a native command") to (sw == 0x9100 || sw == 0x91AF)
        sw ushr 8 == 0x6C -> "Wrong length, right is ${sw and 0xFF}" to false
        sw and 0xFFF0 == 0x63C0 -> "Verification failed, ${sw and 0xF} tries left" to false
        else -> (STATUS[sw] ?: STATUS_CLASS[sw ushr 8] ?: "Unknown status") to false
    }

    companion object {
        /** The command that begins like this, null if that cannot be told yet. */
        fun commandName(d: ByteArray): String? = if (d.size < 2) null else name(d.u8(0), d.u8(1))

        private fun String.fill(vararg a: String): String {
            var s = this
            for (x in a) s = s.replaceFirst("%s", x)
            return s
        }

        private fun name(cla: Int, ins: Int): String = when {
            cla and 0xF0 == 0x80 && ins == 0xA8 -> "GET PROCESSING OPTIONS"
            cla and 0xF0 == 0x80 && ins == 0xAE -> "GENERATE AC"
            cla and 0xF0 == 0x80 && ins == 0x2A -> "COMPUTE CRYPTOGRAPHIC CHECKSUM"
            cla and 0xF0 == 0x80 && ins == 0xEA -> "EXCHANGE RELAY RESISTANCE DATA"
            cla == 0x90 -> "Native command %s".fill(byteArrayOf(ins.toByte()).hex())
            else -> NAMES[ins] ?: "Command %s".fill(byteArrayOf(ins.toByte()).hex())
        }

        /** Card number, the tracks, the name */
        private val PRIVATE = setOf(0x5A, 0x57, 0x56, 0x9F6B, 0x5F20)

        private val NAMES = mapOf(
            0x04 to "DEACTIVATE FILE", 0x0E to "ERASE BINARY", 0x20 to "VERIFY", 0x21 to "VERIFY",
            0x22 to "MANAGE SECURITY ENVIRONMENT", 0x24 to "CHANGE REFERENCE DATA", 0x2A to "PERFORM SECURITY OPERATION",
            0x2C to "RESET RETRY COUNTER", 0x44 to "ACTIVATE FILE", 0x46 to "GENERATE ASYMMETRIC KEY PAIR",
            0x70 to "MANAGE CHANNEL", 0x82 to "EXTERNAL AUTHENTICATE", 0x84 to "GET CHALLENGE", 0x86 to "GENERAL AUTHENTICATE",
            0x87 to "GENERAL AUTHENTICATE", 0x88 to "INTERNAL AUTHENTICATE", 0xA2 to "SEARCH RECORD", 0xA4 to "SELECT",
            0xB0 to "READ BINARY", 0xB1 to "READ BINARY", 0xB2 to "READ RECORD", 0xB3 to "READ RECORD", 0xC0 to "GET RESPONSE",
            0xC2 to "ENVELOPE", 0xCA to "GET DATA", 0xCB to "GET DATA", 0xD0 to "WRITE BINARY", 0xD2 to "WRITE RECORD",
            0xD6 to "UPDATE BINARY", 0xD7 to "UPDATE BINARY", 0xDA to "PUT DATA", 0xDB to "PUT DATA", 0xDC to "UPDATE RECORD",
            0xE0 to "CREATE FILE", 0xE2 to "APPEND RECORD", 0xE4 to "DELETE FILE", 0xE6 to "TERMINATE DF",
            0xE8 to "TERMINATE EF", 0xFE to "TERMINATE CARD USAGE",
        )
        private val STATUS = mapOf(
            0x6283 to "Selected file is deactivated", 0x6300 to "Verification failed", 0x6581 to "Memory failure",
            0x6700 to "Wrong length", 0x6881 to "Logical channel not supported", 0x6882 to "Secure messaging not supported",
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
