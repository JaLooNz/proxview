package proxview.core.trace

import proxview.core.apdu.ApduAssembler

/** What a byte is for. */
enum class ByteRole(val label: String) {
    /** Of ISO/IEC 14443 or FeliCa: block headers, lengths, checksums */
    FRAMING("Framing"),
    PAYLOAD("Payload"),
    CLA("CLA"),
    INS("INS"),
    P1("P1"),
    P2("P2"),
    LC("Lc"),
    DATA("Data"),
    LE("Le"),
    STATUS("SW1 SW2"),
}

/** Bytes that belong together, `to` is the one after the last. `label` is more exact than the role: PCB, CRC. */
data class Segment(val from: Int, val to: Int, val role: ByteRole, val label: String = role.label)

object ApduSegments {
    /**
     * The parts of an APDU, ISO/IEC 7816-4, short or extended length. `complete`: it has all of its bytes, otherwise it is the
     * beginning of a chained one. All of it is payload when it does not fit: a card can take commands of its own.
     * `native`: it is one of those, with a code or a status in front.
     */
    fun of(d: ByteArray, response: Boolean, complete: Boolean, native: Boolean = false): List<Segment> {
        val n = d.size
        if (native && n > 0) {
            val first = if (response) Segment(0, 1, ByteRole.STATUS, "Status") else Segment(0, 1, ByteRole.INS, "Command")
            return if (n == 1) listOf(first) else listOf(first, Segment(1, n, ByteRole.DATA))
        }
        val payload = if (n == 0) emptyList() else listOf(Segment(0, n, ByteRole.PAYLOAD))
        if (response) {
            if (!complete) return if (n == 0) payload else listOf(Segment(0, n, ByteRole.DATA))
            if (n < 2 || d.u8(n - 2) ushr 4 !in setOf(6, 9)) return payload
            return parts(0 to n - 2 to ByteRole.DATA, n - 2 to n to ByteRole.STATUS)
        }
        if (n < 4 || d.u8(0) == 0xFF) return payload
        val head = arrayOf(0 to 1 to ByteRole.CLA, 1 to 2 to ByteRole.INS, 2 to 3 to ByteRole.P1, 3 to 4 to ByteRole.P2)
        if (n == 4) return parts(*head)
        if (n == 5 && complete) return parts(*head, 4 to 5 to ByteRole.LE)
        val extended = d.u8(4) == 0 && n >= 7
        if (extended && n == 7 && complete) return parts(*head, 4 to 7 to ByteRole.LE)
        val start = if (extended) 7 else 5
        val end = start + if (extended) d.u8(5) shl 8 or d.u8(6) else d.u8(4)
        val le = n - end
        if (complete && (end == start || le < 0 || le > if (extended) 2 else 1)) return payload
        return parts(*head, 4 to start to ByteRole.LC, start to minOf(end, n) to ByteRole.DATA, end to n to ByteRole.LE)
    }

    private fun parts(vararg p: Pair<Pair<Int, Int>, ByteRole>) = p.filter { it.first.second > it.first.first }.map { Segment(it.first.first, it.first.second, it.second) }
}

/** The parts of a frame. `place` is where its data belongs in an APDU, null if it carries none. */
object FrameSegments {
    fun of(f: Frame, place: ApduAssembler.Place?): List<Segment> {
        val d = f.data
        val n = d.size
        val out = ArrayList<Segment>()
        fun framing(from: Int, to: Int, label: String) {
            if (to > from) out += Segment(from, to, ByteRole.FRAMING, label)
        }
        if (f.type == CardType.F) {
            framing(0, 2, "Sync")
            framing(2, 3, "LEN")
            if (n > 5) out += Segment(3, n - 2, ByteRole.PAYLOAD)
            framing(maxOf(3, n - 2), n, "CRC")
            return out
        }
        val end = if (f.crc == CrcState.NONE || n < 3) n else n - 2
        var from = 0
        when {
            f.name == "SELECT" || f.name == "ANTICOLLISION command" -> {
                framing(0, 1, "SEL")
                framing(1, minOf(2, n), "NVB")
                from = minOf(2, n)
                if (f.name == "SELECT") {
                    out += Segment(2, 6, ByteRole.PAYLOAD, "UID")
                    framing(6, 7, "BCC")
                    from = 7
                }
            }
            f.name == "ANTICOLLISION response" && n == 5 -> {
                out += Segment(0, 4, ByteRole.PAYLOAD, "UID")
                framing(4, 5, "BCC")
                from = 5
            }
            isBlock(f.name) -> {
                val pcb = d.u8(0)
                framing(0, 1, "PCB")
                from = 1
                if (pcb and 0x08 != 0 && from < end) framing(from, ++from, "CID")
                if (f.name == "I-block" && pcb and 0x04 != 0 && from < end) framing(from, ++from, "NAD")
                if (f.name == "I-block" && place != null) {
                    for (s in ApduSegments.of(place.soFar, f.response, place.last, place.native >= 0)) {
                        val a = maxOf(s.from - place.offset, 0) + from
                        val b = s.to - place.offset + from
                        if (b > a) out += s.copy(from = a, to = minOf(b, end))
                    }
                    from = end
                } else if (f.name != "I-block" && from < end) {
                    framing(from, end, if (f.name == "S(WTX)") "WTXM" else "INF")
                    from = end
                }
            }
        }
        if (from < end) out += Segment(from, end, ByteRole.PAYLOAD)
        framing(end, n, "CRC")
        return out
    }

    private fun isBlock(name: String) = name == "I-block" || name.startsWith("R(") || name.startsWith("S(")
}
