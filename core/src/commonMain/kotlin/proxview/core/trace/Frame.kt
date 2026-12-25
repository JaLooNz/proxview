package proxview.core.trace

/** `title`: FeliCa is NFC-F, many call it type C, which it never became in ISO/IEC 14443. */
enum class CardType(val letter: Char, val short: String, val title: String) {
    A('A', "A", "Type A"), B('B', "B", "Type B"), F('F', "FeliCa", "FeliCa (NFC-F, \"type C\")")
}

enum class CrcState { NONE, OK, BAD }

/** A frame with everything that follows from the ones before it. */
class Frame(
    val number: Int,
    val type: CardType,
    val response: Boolean,
    /** "REQA", "I-block", empty if there is no name for it */
    val name: String,
    val data: ByteArray,
    /** 7 for a short frame of type A, 0 for whole bytes */
    val bits: Int,
    val crc: CrcState,
    /** Carrier periods from the start of the capture */
    val start: Long,
    val end: Long,
    /** The bytes with a wrong parity */
    val parityErrors: IntArray,
) {
    val startUs get() = tenths(start) / 10.0
    val endUs get() = tenths(end) / 10.0

    companion object {
        /** Tenths of a microsecond, rounded the way the desktop client does it. */
        fun tenths(periods: Long): Long = (periods * 4000 + 2712) / 5424
    }
}

/** What a reader sends over and over while there is no card. HLTA is the end of a session too: only after others. */
internal fun Frame.isPoll(afterPoll: Boolean) = !response && when (type) {
    CardType.F -> data.u8(3) == 0
    else -> name in POLLS || (afterPoll && name == "HLTA") ||
        (data.size == 5 && data.u8(0) == FrameDecoder.REQB)          // with a wrong CRC as well
}

private val POLLS = setOf("REQA", "WUPA", "REQB", "WUPB", "VASUP-A", "VASUP-B")

/**
 * Finds out type, name and CRC of the frames. The device writes no type into the trace of its combined sniffer, but
 * it logs one type at a time, starting with a polling command: this follows the reader. Same rules as `trace export`
 * of the desktop client, and a checksum that is right for the other type only tells as well: a recording can begin in the
 * middle, and there are type B cards that are not called with REQB.
 */
class FrameDecoder {
    private var typeB = false
    private var ownCommands: Boolean? = null    // true: the card is none of ISO/IEC 14443-4, null: not known
    private var lastCommand = ""
    private var number = 0
    private var felicaBit = 64

    fun decode(r: TraceRecord): Frame {
        val d = r.data
        if (isFelica(d)) return felica(r)

        val short = !r.response && d.size == 1 && r.duration in SHORTEST_FRAME until SHORT_FRAME
        if (!r.response) {
            if (short && (d.u8(0) == 0x26 || d.u8(0) == 0x52)) {
                // only a real REQA/WUPA switches to type A; a one-byte noise frame keeps the current type
                typeB = false
            } else if (d.size > 2) {
                if (Crc.B.check(d)) typeB = true else if (Crc.A.check(d)) typeB = false
            }
            if (short || (d.size == 4 && d.u8(0) == 0xE0)) ownCommands = null
        } else if (typeB && lastCommand.isEmpty() && d.size > 4 && Crc.A.check(d)) {
            typeB = false
        } else if (!typeB && lastCommand.isEmpty() && d.size > 4 && Crc.B.check(d)) {
            typeB = true
        }
        val type = if (typeB) CardType.B else CardType.A
        val bits = if (short && !typeB) 7 else 0

        // the duration saturates in a long frame, at 106 kbit/s then
        val duration = if (r.duration == 0xFFFF) (if (typeB) d.size * 10 + 22 else d.size * 9 + 1) * 128 else r.duration

        val good = (if (typeB) Crc.B else Crc.A).check(d)
        var name = name(d, r.response, bits)
        // noise of a card before its answer: the answer still belongs to the command
        val fragment = r.response && d.size < 4 && (typeB || lastCommand in SLOW_COMMANDS) && !good
        if (fragment) {
            name = ""
        } else {
            lastCommand = if (r.response) "" else name
        }
        val crc = when {
            good -> CrcState.OK
            d.size < 3 || name in WITHOUT_CRC || (name.isEmpty() && d.size < 5) -> CrcState.NONE
            else -> CrcState.BAD
        }
        if (name == "SAK" && good && d.u8(0) and 0x24 == 0) ownCommands = true
        if (typeB && good && !r.response) when (name) {
            "REQB", "WUPB" -> ownCommands = null
            "ATTRIB" -> ownCommands = false
            "" -> if (ownCommands == null) ownCommands = true
        }
        return Frame(++number, type, r.response, name, d, bits, crc, r.start, r.start + duration, if (typeB) NO_ERRORS else parityErrors(r, bits))
    }

    private fun felica(r: TraceRecord): Frame {
        // the sniffer counts from 48 bits before the sync code
        val bits = 48 + r.data.size * 8
        val duration = if (r.duration == 0xFFFF) bits * felicaBit else r.duration.also { felicaBit = if (it < bits * 48) 32 else 64 }
        lastCommand = ""
        val good = Crc.F.check(r.data, 2)
        return Frame(++number, CardType.F, r.response, felicaName(r.data), r.data, 0, if (good) CrcState.OK else CrcState.BAD, r.start, r.start + duration, NO_ERRORS)
    }

    private fun parityErrors(r: TraceRecord, bits: Int): IntArray {
        if (bits != 0) return NO_ERRORS
        var bad: ArrayList<Int>? = null
        for (i in r.data.indices) {
            val sent = r.parity.u8(i / 8) ushr (7 - i % 8) and 1
            if (sent != 1 - (r.data.u8(i).countOneBits() and 1)) (bad ?: ArrayList<Int>().also { bad = it }) += i
        }
        return bad?.toIntArray() ?: NO_ERRORS
    }

    private fun name(d: ByteArray, response: Boolean, bits: Int): String {
        val n = d.size
        val c = d.u8(0)
        // what looks like a block is none
        val block = if (ownCommands == true) "" else blockName(d)
        if (response) return ANSWERS[lastCommand] ?: block
        if (typeB) {
            return when {
                n == 5 && c == REQB -> if (d.u8(2) and 0x08 != 0) "WUPB" else "REQB"
                n == 3 && c and 0x0F == 0x05 -> "Slot-MARKER"
                n >= 11 && c == 0x1D -> "ATTRIB"
                n == 7 && c == 0x50 -> "HLTB"
                n > 3 && c == ECP -> "VASUP-B"
                else -> block
            }
        }
        if (bits == 7) return if (c == 0x26) "REQA" else if (c == 0x52) "WUPA" else ""
        return when {
            n > 3 && c == ECP -> "VASUP-A"
            n == 4 && c == 0x50 && d.u8(1) == 0 -> "HLTA"
            n == 9 && c in SELECTS && d.u8(1) == 0x70 -> "SELECT"
            n >= 2 && c in SELECTS && d.u8(1) in 0x20..0x6F -> "ANTICOLLISION command"
            n == 4 && c == 0xE0 -> "RATS"
            n in 4..5 && c and 0xF0 == 0xD0 -> "PPS"
            else -> block
        }
    }

    companion object {
        /** 7 bits with start and end are 1056 periods or less, a byte is 1200. */
        const val SHORT_FRAME = 1120
        /** Less than this is a glitch */
        const val SHORTEST_FRAME = 800
        const val REQB = 0x05
        const val ECP = 0x6A
        private val SELECTS = setOf(0x93, 0x95, 0x97)
        private val NO_ERRORS = IntArray(0)
        private val SLOW_COMMANDS = setOf("RATS", "PPS", "ATTRIB")
        private val WITHOUT_CRC = setOf("ATQA", "ANTICOLLISION command", "ANTICOLLISION response")
        private val ANSWERS = mapOf(
            "REQA" to "ATQA", "WUPA" to "ATQA", "ANTICOLLISION command" to "ANTICOLLISION response", "SELECT" to "SAK",
            "RATS" to "ATS", "PPS" to "PPS response", "REQB" to "ATQB", "WUPB" to "ATQB", "Slot-MARKER" to "ATQB",
            "ATTRIB" to "ATTRIB response", "HLTB" to "HLTB response",
        )
        private val FELICA = mapOf(
            0x00 to "POLLING", 0x01 to "POLLING RES", 0x02 to "REQUEST SERVICE", 0x03 to "REQUEST SERVICE RES",
            0x04 to "REQUEST RESPONSE", 0x05 to "REQUEST RESPONSE RES", 0x06 to "READ WITHOUT ENCRYPTION",
            0x07 to "READ WITHOUT ENCRYPTION RES", 0x08 to "WRITE WITHOUT ENCRYPTION",
            0x09 to "WRITE WITHOUT ENCRYPTION RES", 0x0A to "SEARCH SERVICE CODE", 0x0B to "SEARCH SERVICE CODE RES",
            0x0C to "REQUEST SYSTEM CODE", 0x0D to "REQUEST SYSTEM CODE RES", 0x0E to "REQUEST BLOCK INFORMATION",
            0x0F to "REQUEST BLOCK INFORMATION RES", 0x10 to "AUTHENTICATION1", 0x11 to "AUTHENTICATION1 RES",
            0x12 to "AUTHENTICATION2", 0x13 to "AUTHENTICATION2 RES", 0x14 to "READ", 0x15 to "READ RES", 0x16 to "WRITE",
            0x17 to "WRITE RES", 0x1A to "REQUEST CODE LIST", 0x1B to "REQUEST CODE LIST RES",
            0x1E to "REQUEST BLOCK INFORMATION EX", 0x1F to "REQUEST BLOCK INFORMATION EX RES", 0x20 to "SET PARAMETER",
            0x21 to "SET PARAMETER RES", 0x22 to "GET CONTAINER ISSUE INFORMATION",
            0x23 to "GET CONTAINER ISSUE INFORMATION RES", 0x24 to "GET AREA INFORMATION",
            0x25 to "GET AREA INFORMATION RES", 0x28 to "GET NODE PROPERTY", 0x29 to "GET NODE PROPERTY RES",
            0x2E to "GET CONTAINER PROPERTY", 0x2F to "GET CONTAINER PROPERTY RES", 0x32 to "REQUEST SERVICE v2",
            0x33 to "REQUEST SERVICE v2 RES", 0x34 to "INTERNAL AUTHENTICATE AND READ",
            0x35 to "INTERNAL AUTHENTICATE AND READ RES", 0x36 to "EXTERNAL AUTHENTICATE AND WRITE",
            0x37 to "EXTERNAL AUTHENTICATE AND WRITE RES", 0x38 to "GET SYSTEM STATUS", 0x39 to "GET SYSTEM STATUS RES",
            0x3A to "REQUEST PRODUCT INFORMATION", 0x3B to "REQUEST PRODUCT INFORMATION RES",
            0x3C to "REQUEST SPECIFICATION VERSION", 0x3D to "REQUEST SPECIFICATION VERSION RES", 0x3E to "RESET MODE",
            0x3F to "RESET MODE RES", 0x40 to "AUTHENTICATION1 v2", 0x41 to "AUTHENTICATION1 v2 RES",
            0x42 to "AUTHENTICATION2 v2", 0x43 to "AUTHENTICATION2 v2 RES", 0x44 to "READ v2", 0x45 to "READ v2 RES",
            0x46 to "WRITE v2", 0x47 to "WRITE v2 RES", 0x48 to "DELETE KEY", 0x49 to "DELETE KEY RES",
            0x4C to "UPDATE RANDOM ID", 0x4D to "UPDATE RANDOM ID RES", 0x52 to "REGISTER AREA v2",
            0x53 to "REGISTER AREA v2 RES", 0x54 to "REGISTER SERVICE v2", 0x55 to "REGISTER SERVICE v2 RES",
            0x56 to "REGISTER ISSUE ID EX v2", 0x57 to "REGISTER ISSUE ID EX v2 RES", 0x58 to "SEPARATE SYSTEM v2",
            0x59 to "SEPARATE SYSTEM v2 RES", 0x5E to "CHANGE SYSTEM BLOCK v2", 0x5F to "CHANGE SYSTEM BLOCK v2 RES",
            0x70 to "GET CONTAINER ID", 0x71 to "GET CONTAINER ID RES", 0x78 to "SET NODE PROPERTY",
            0x79 to "SET NODE PROPERTY RES", 0x80 to "REGISTER ISSUE ID", 0x81 to "REGISTER ISSUE ID RES",
            0x82 to "REGISTER AREA", 0x83 to "REGISTER AREA RES", 0x84 to "REGISTER SERVICE",
            0x85 to "REGISTER SERVICE RES", 0x86 to "REGISTER ISSUE ID EX", 0x87 to "REGISTER ISSUE ID EX RES",
            0x88 to "SEPARATE SYSTEM", 0x89 to "SEPARATE SYSTEM RES", 0x8E to "CHANGE SYSTEM BLOCK",
            0x8F to "CHANGE SYSTEM BLOCK RES", 0x90 to "REGISTER MANUFACTURE ID", 0x91 to "REGISTER MANUFACTURE ID RES",
            0x92 to "SELF DIAGNOSIS", 0x93 to "SELF DIAGNOSIS RES", 0xA4 to "CHANGE ACTIVE INTERFACE",
            0xA5 to "CHANGE ACTIVE INTERFACE RES", 0xA8 to "RESET INTERFACE", 0xA9 to "RESET INTERFACE RES",
            0xAA to "PROPOSE ADHOC", 0xAB to "PROPOSE ADHOC RES", 0xAC to "START ADHOC MODE",
            0xAD to "START ADHOC MODE RES", 0xAE to "FALP TERMINATE ADHOC", 0xB0 to "PUSH", 0xB1 to "PUSH RES",
            0xBC to "FALP TRANSMIT DATA",
        )

        fun isFelica(d: ByteArray) = d.size >= 4 && d.u8(0) == 0xB2 && d.u8(1) == 0x4D

        fun felicaName(d: ByteArray) = FELICA[d.u8(3)] ?: "?"

        /** The blocks of ISO/IEC 14443-4, the same for both types. */
        fun blockName(d: ByteArray): String {
            val n = d.size
            if (n < 3) return ""
            val c = d.u8(0)
            return when {
                c and 0xE2 == 0x02 -> "I-block"
                c and 0xE6 == 0xA2 && n <= 4 -> if (c and 0x10 != 0) "R(NAK)" else "R(ACK)"
                c and 0xF7 == 0xC2 && n <= 4 -> "S(DESELECT)"
                c and 0xF7 == 0xF2 && n <= 5 -> "S(WTX)"
                c and 0xF7 == 0xF0 -> "S(PARAMETERS)"
                else -> ""
            }
        }
    }
}
