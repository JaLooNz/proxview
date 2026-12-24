package proxview.core.trace

import proxview.core.apdu.Apdu
import proxview.core.apdu.ApduAssembler
import proxview.core.apdu.ApduDecoder
import proxview.core.apdu.ApduText

/** What a frame says: a name for lists, and lines with what is in it. */
class FrameText(val title: String, val details: List<String>)

/** Reads the frames of ISO/IEC 14443-3 and -4, FeliCa and the commands of common memory cards. Give it every frame in order. */
class FrameReader {
    private var active = false              // blocks from here on
    private var secret = false              // after an authentication of a memory card

    /** `place`, `apdu` and `text`: what ApduAssembler and ApduDecoder made of this frame */
    fun read(f: Frame, place: ApduAssembler.Place?, apdu: Apdu?, text: ApduText?): FrameText {
        if (f.type == CardType.F) return felica(f)
        val d = f.data
        val good = f.crc != CrcState.BAD
        if (f.name in POLLS) {
            active = false
            secret = false
        }
        val out = ArrayList<String>()
        var title = f.name
        if (good) when (f.name) {
            "REQA", "WUPA" -> out += if (f.name == "REQA") "Calls idle type A cards" else "Calls all type A cards, halted ones as well"
            "ATQA" -> atqa(d, out)
            "ANTICOLLISION command" -> {
                title = "ANTICOLLISION level ${level(d)}"
                val bits = ((d.u8(1) ushr 4) - 2) * 8 + (d.u8(1) and 15)
                out += if (bits == 0) "Asks for the whole UID" else "Knows $bits bits of the UID"
            }
            "ANTICOLLISION response" -> if (d.size == 5) {
                uid(d, 0, out)
                if (d.u8(0) xor d.u8(1) xor d.u8(2) xor d.u8(3) != d.u8(4)) out += "The check byte is wrong"
            }
            "SELECT" -> {
                title = "SELECT level ${level(d)}"
                uid(d, 2, out)
            }
            "SAK" -> sak(d.u8(0), out)
            "RATS" -> {
                out += "The reader takes frames of ${size(d.u8(1) ushr 4)} bytes"
                out += "Number of the card (CID): ${d.u8(1) and 15}"
            }
            "ATS" -> ats(d, out)
            "PPS" -> if (d.size == 5) rates(d.u8(2) and 3, d.u8(2) ushr 2 and 3, out)
            "REQB", "WUPB" -> {
                out += if (d.u8(1) == 0) "All kinds of applications" else "Application family ${d.hex("", 1, 2)}"
                out += "${1 shl (d.u8(2) and 7)} time slots"
                if (d.u8(2) and 0x10 != 0) out += "Extended ATQB is supported"
            }
            "ATQB" -> atqb(d, out)
            "ATTRIB" -> {
                out += "Identifier ${d.hex("", 1, 5)}"
                out += "The reader takes frames of ${size(d.u8(6) and 15)} bytes"
                rates(d.u8(6) ushr 4 and 3, d.u8(6) ushr 6, out)
                out += "Number of the card (CID): ${d.u8(8) and 15}"
            }
            "ATTRIB response" -> out += "Number of the card (CID): ${d.u8(0) and 15}"
            "HLTA", "HLTB" -> out += "The card is to be quiet until it is woken up"
            "Slot-MARKER" -> title = "Slot-MARKER ${(d.u8(0) ushr 4) + 1}"
            "VASUP-A", "VASUP-B" -> out += "Enhanced contactless polling, tells phones what the reader is for"
            "I-block" -> title = block(f, place, apdu, text, out)
            "R(ACK)", "R(NAK)" -> {
                title = "${f.name} ${d.u8(0) and 1}"
                out += if (f.name == "R(NAK)") "Asks again, or whether the card is still there" else if (f.response) "Got block ${d.u8(0) and 1}" else "Got it, go on with block ${d.u8(0) and 1}"
            }
            "S(WTX)" -> {
                val m = d.u8(d.size - 3) and 0x3F
                title = "S(WTX) $m"
                out += if (f.response) "The card asks for $m times its waiting time" else "The reader grants $m times the waiting time"
            }
            "S(DESELECT)" -> out += if (f.response) "The card is halted" else "The reader is done with the card"
            "" -> if (!f.response && !active && !secret) memory(d, out)?.let { title = it }
        }
        if (f.name == "ATS" || f.name == "ATTRIB response") active = true
        if (secret && f.name.isEmpty()) out += "Probably encrypted"
        if (title.startsWith("AUTH")) secret = true
        return FrameText(title, out)
    }

    private fun block(f: Frame, place: ApduAssembler.Place?, apdu: Apdu?, text: ApduText?, out: MutableList<String>): String {
        val pcb = f.data.u8(0)
        val n = "I-block ${pcb and 1}"
        if (place == null) return n
        out += "Block number ${pcb and 1}" + if (place.last) "" else ", more follows"
        if (place.offset > 0) out += "Goes on at byte ${place.offset} of the APDU"
        if (apdu != null && text != null) {
            if (!f.response) out += text.details.filter { l -> HEADER.any(l::startsWith) }
            return "$n: ${text.title}"
        }
        val name = if (f.response) "part of a response" else ApduDecoder.commandName(place.soFar)?.let { "$it, part" } ?: "part of a command"
        return "$n: $name"
    }

    private fun level(d: ByteArray) = (d.u8(0) - 0x93) / 2 + 1

    private fun uid(d: ByteArray, at: Int, out: MutableList<String>) {
        // the cascade tag says that more of it comes
        out += if (d.u8(at) == 0x88) "UID begins with ${d.hex("", at + 1, at + 4)}" else "UID ${d.hex("", at, at + 4)}, all of it or its end"
    }

    private fun atqa(d: ByteArray, out: MutableList<String>) {
        if (d.size < 2) return
        out += "UID of ${listOf("4", "7", "10", "?")[d.u8(0) ushr 6]} bytes"
        if (d.u8(0) and 0x1F == 0) out += "No bit frame anticollision"
        if (d.u8(1) and 15 != 0) out += "Proprietary bits ${byteArrayOf((d.u8(1) and 15).toByte()).hex()}"
    }

    private fun sak(s: Int, out: MutableList<String>) {
        if (s and 0x04 != 0) {
            out += "The UID goes on at the next level"
            return
        }
        out += "The UID is complete"
        out += if (s and 0x20 != 0) "ISO/IEC 14443-4: takes RATS and APDUs" else "No ISO/IEC 14443-4, commands of its own"
        if (s and 0x40 != 0) out += "ISO/IEC 18092 (NFC-DEP)"
    }

    private fun size(code: Int) = SIZES[minOf(code, SIZES.lastIndex)]

    private fun ms(periods: Long): String = (periods * 100 / 13560).let { "${it / 100}.${(it % 100).toString().padStart(2, '0')} ms" }

    private fun ats(d: ByteArray, out: MutableList<String>) {
        val end = d.size - 2
        if (end < 2) return
        val t0 = d.u8(1)
        out += "The card takes frames of ${size(t0 and 15)} bytes"
        var p = 2
        if (t0 and 0x10 != 0 && p < end) speeds(d.u8(p++), out)
        if (t0 and 0x20 != 0 && p < end) {
            val tb = d.u8(p++)
            out += "Answers within ${ms(4096L shl (tb ushr 4).let { if (it == 15) 4 else it })} (FWI ${tb ushr 4})"
            if (tb and 15 in 1..14) out += "Wants a pause of ${ms(4096L shl (tb and 15))} now (SFGI ${tb and 15})"
        }
        if (t0 and 0x40 != 0 && p < end) {
            val tc = d.u8(p++)
            out += "CID ${if (tc and 2 != 0) "yes" else "no"}, NAD ${if (tc and 1 != 0) "yes" else "no"}"
        }
        if (p < end) out += "Historical bytes ${d.hex("", p, end)}"
    }

    private fun speeds(t: Int, out: MutableList<String>) {
        fun list(bits: Int) = listOf(106) + (0..2).filter { bits ushr it and 1 != 0 }.map { 212 shl it }
        out += "To the reader ${list(t ushr 4 and 7).joinToString(", ")} kbit/s, to the card ${list(t and 7).joinToString(", ")} kbit/s"
        if (t and 0x80 != 0) out += "The same bit rate both ways only"
    }

    private fun rates(reader: Int, card: Int, out: MutableList<String>) {
        out += "From here on ${106 shl reader} kbit/s to the card, ${106 shl card} kbit/s to the reader"
    }

    private fun atqb(d: ByteArray, out: MutableList<String>) {
        if (d.size < 14) return
        out += "Identifier ${d.hex("", 1, 5)}"
        out += "Application data ${d.hex("", 5, 9)}"
        speeds(d.u8(9), out)
        out += "The card takes frames of ${size(d.u8(10) ushr 4)} bytes"
        out += if (d.u8(10) and 1 != 0) "ISO/IEC 14443-4: takes APDUs" else "No ISO/IEC 14443-4"
        out += "Answers within ${ms(4096L shl (d.u8(11) ushr 4).let { if (it == 15) 4 else it })} (FWI ${d.u8(11) ushr 4})"
    }

    /** Null if it is none of the known ones. */
    private fun memory(d: ByteArray, out: MutableList<String>): String? {
        val n = d.size - 2
        val c = d.u8(0)
        val at = if (n > 1) d.u8(1) else 0
        return when {
            n == 2 && c == 0x60 -> "AUTH with key A, block $at".also { out += "What follows is encrypted" }
            n == 2 && c == 0x61 -> "AUTH with key B, block $at".also { out += "What follows is encrypted" }
            n == 2 && c == 0x30 -> "READ $at"
            n == 2 && c == 0xA0 -> "WRITE $at"
            n == 6 && c == 0xA2 -> "WRITE page $at"
            n == 1 && c == 0x60 -> "GET VERSION"
            n == 3 && c == 0x3A -> "FAST READ $at to ${d.u8(2)}"
            n == 5 && c == 0x1B -> "PASSWORD AUTHENTICATION"
            n == 2 && c == 0x39 -> "READ COUNTER $at"
            n == 2 && c == 0x3C -> "READ SIGNATURE"
            n == 2 && c == 0x1A -> "AUTHENTICATE"
            else -> null
        }
    }

    private fun felica(f: Frame): FrameText {
        val d = f.data
        val out = ArrayList<String>()
        if (f.crc != CrcState.OK) return FrameText(f.name, out)
        val code = d.u8(3)
        val end = d.size - 2
        if (code == 0 && end >= 8) {
            out += if (d.u8(4) == 0xFF && d.u8(5) == 0xFF) "All systems" else "System ${d.hex("", 4, 6)}"
            out += "${d.u8(7) + 1} time slots"
        } else if (code != 0 && end >= 12) {
            out += "Card (IDm) ${d.hex("", 4, 12)}"
            if (code == 1 && end >= 20) out += "Parameters (PMm) ${d.hex("", 12, 20)}"
            if (code in setOf(0x07, 0x09) && end >= 14) out += if (d.u8(12) == 0) "OK" else "Error ${d.hex("", 12, 14)}"
        }
        return FrameText(f.name, out)
    }

    private companion object {
        val HEADER = listOf("Class ", "P1 ", "P2 ")
        val POLLS = setOf("REQA", "WUPA", "REQB", "WUPB")
        val SIZES = intArrayOf(16, 24, 32, 40, 48, 64, 96, 128, 256, 512, 1024, 2048, 4096)
    }
}
