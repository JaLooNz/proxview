package proxview.core.conformance

import proxview.core.apdu.Native
import proxview.core.apdu.Tlv
import proxview.core.live.CaptureModel
import proxview.core.live.Timeline
import proxview.core.trace.CardType
import proxview.core.trace.Crc
import proxview.core.trace.CrcState
import proxview.core.trace.Frame
import proxview.core.trace.u8

/**
 * How the reader (PCD) takes answers that no card may give: too long, cut off, with reserved values or out of turn. An
 * emulated card sends them, the capture has the reaction. ISO/IEC 14443 leaves it to the reader how it recovers, so any
 * orderly way is right: ask again, deselect, halt, poll anew, or take the field away. Wrong is to go on as if the answer
 * were good.
 *
 * A capture sees the air, not the memory of the reader. An overflow shows only by what follows from it: a wrong answer is
 * used, the reader's own frames are damaged, or nothing comes anymore.
 *
 * Each case is there only if the capture has its stimulus.
 */
internal class ReaderExceptions(private val model: CaptureModel, private val frames: List<Frame>, polls: List<Long>, private val emv: Boolean) {
    class Case(val id: String, val title: String, val verdict: Verdict, val detail: String)

    private enum class Reaction { ACCEPTED, REFUSED, UNCLEAR, NONE }

    /** `ambiguous`: a misread of the sniffer looks the same, so that the reader went on proves nothing */
    private class Stimulus(val at: Int, val id: String, val reaction: Reaction, val ambiguous: Boolean = false)

    /** When a session is over without a frame in the list: polls that nobody answered, the field going */
    private val ends = (polls + model.field.filter { !it.on }.map { it.at }).sorted()

    private val stimuli = ArrayList<Stimulus>()

    fun cases(): List<Case> {
        find()
        return buildList {
            for ((id, title) in TITLES) {
                val mine = stimuli.filter { it.id == id }
                if (mine.isNotEmpty()) add(grade(id, title, mine))
            }
            if (stimuli.isNotEmpty()) {
                add(alive())
                add(sound())
            }
        }
    }

    private fun grade(id: String, title: String, mine: List<Stimulus>): Case {
        val accepted = mine.count { it.reaction == Reaction.ACCEPTED && !it.ambiguous }
        val refused = mine.count { it.reaction == Reaction.REFUSED }
        val open = mine.size - accepted - refused
        val verdict = if (accepted > 0) Verdict.FAIL else if (refused > 0 && open == 0) Verdict.PASS else Verdict.NOT_OBSERVED
        val unsure = mine.count { it.reaction == Reaction.ACCEPTED && it.ambiguous }
        val detail = "${mine.size} sent, the reader refused $refused and used $accepted" +
            (if (open > unsure) ", no clear reaction to ${open - unsure}" else "") +
            if (unsure > 0) ", went on after $unsure that the sniffer may have misread" else ""
        return Case(id, title, verdict, detail)
    }

    // ---- what the card did wrong ----

    private fun find() {
        var part4 = false
        var fsd = 256               // the most that the reader takes
        var command = ByteArray(0)  // of the reader, chained blocks put together
        var open = false            // more of it follows
        var answer = 0              // bytes of the card's answer so far
        var last = 0                // of these in the block before
        var fwt = WAIT_UNIT shl 4   // the card has to answer in this time
        for (i in frames.indices) {
            val f = frames[i]
            val d = f.data
            val good = f.crc == CrcState.OK
            if (!f.response) {
                if (part4 && good && (f.name == "I-block" || f.name == "S(WTX)")) unanswered(i, waiting(f, fwt))
                when {
                    f.name in POLLS || f.name == "HLTA" || f.name == "S(DESELECT)" -> part4 = false
                    f.name == "RATS" && good -> { part4 = false; fsd = frameSize(d.u8(1) ushr 4) }
                    f.name == "ATTRIB" && good -> { part4 = false; fsd = frameSize(d.u8(6) and 0x0F) }
                    f.name == "I-block" && good -> {
                        command = (if (open) command else ByteArray(0)) + inf(d)
                        open = d.u8(0) and 0x10 != 0
                        answer = 0
                        last = 0
                    }
                }
                continue
            }
            val asked = before(i)
            // what comes before another frame of the card was noise
            val final = frames.getOrNull(i + 1)?.response != true
            if (asked == null || !final || f.type == CardType.F) continue
            val intact = f.type == CardType.B || f.parityErrors.isEmpty()
            when (f.name) {
                "ANTICOLLISION response" -> if (asked.data.size >= 2 && asked.data.u8(1) == 0x20 && intact && d.isNotEmpty()) uid(i, d)
                "SAK" -> if (good && d.size != 3) {
                    react(i, "EXC-PCD-SAK") { it.name == "RATS" || nextLevel(it, asked) }
                } else if (good && d.u8(0) and 0x04 != 0 && asked.data.u8(0) == 0x97) {
                    react(i, "EXC-PCD-CASCADE") { it.name == "RATS" || nextLevel(it, asked) }
                }
                "ATS" -> if (good) {
                    if (d.u8(0) != d.size - 2 || d.size > fsd) react(i, "EXC-PCD-ATS") { it.name == "I-block" || it.name == "PPS" }
                    else if (reserved(d)) stimuli += Stimulus(i, RESERVED, Reaction.UNCLEAR)
                    part4 = true
                    open = false
                    fwt = waitingTime(atsFwi(d))
                    continue
                }
                "ATQB" -> if (good && (d.size !in 14..15 || d.u8(0) != 0x50)) {
                    react(i, "EXC-PCD-ATQB") { it.name == "ATTRIB" }
                }
                "ATTRIB response" -> if (good) {
                    part4 = true
                    open = false
                    continue
                }
            }
            if (good && f.name == "ATQB") fwt = waitingTime(if (d.size >= 14) d.u8(11) ushr 4 else 4)
            if (!part4 || asked.crc != CrcState.OK || !isBlock(asked)) continue
            // it asked for no more time, or for less: a reader may wait a bit longer than it has to, but not so long
            if (asked.name != "S(DESELECT)" && f.start - asked.end > waiting(asked, fwt) + GRACE) react(i, "EXC-PCD-FWT", accepts = ::goesOn)
            if (!good) {
                // the sniffer keeps 256 bytes of a frame, which most readers take: what was longer has no checksum here
                if (f.crc == CrcState.BAD && intact && d.size == SNIFFED && fsd <= SNIFFED) {
                    react(i, "EXC-PCD-OVERLONG", accepts = ::goesOn)
                    continue
                }
                val crc = if (f.type == CardType.B) Crc.B else Crc.A
                // the same: a good block with one more byte is the sniffer's
                if (f.crc == CrcState.BAD && intact && !crc.check(d.copyOf(d.size - 1))) react(i, "EXC-PCD-CRC", ambiguous = f.type == CardType.B, accepts = ::goesOn)
                continue
            }
            when {
                isBlock(f) && d.size > fsd -> react(i, "EXC-PCD-OVERLONG", accepts = ::goesOn)
                // only a reader says R(NAK), and only a reader ends the session
                f.name.isEmpty() || f.name == "R(NAK)" || f.name == "S(DESELECT)" && asked.name != "S(DESELECT)" ->
                    react(i, "EXC-PCD-PCB", accepts = ::goesOn)
                f.name == "S(WTX)" && (d.u8(d.size - 3) and 0x3F) !in 1..59 -> react(i, "EXC-PCD-WTXM") { it.name == "S(WTX)" }
                f.name == "I-block" && numbered(asked) && (d.u8(0) xor asked.data.u8(0)) and 1 != 0 -> react(i, "EXC-PCD-BLOCKNUM", accepts = ::goesOn)
            }
            // a wrong block is refused or used as itself, its bytes do not count
            if (f.name != "I-block" || d.size > fsd) continue
            // after R(NAK) the block before comes once more
            if (asked.name == "R(NAK)") answer -= last
            last = inf(d).size
            answer += last
            // data and status of a short APDU, or of one with extended length. Other commands have limits of their own
            val apdu = command.size >= 4 && !Native.isCommand(command)
            val most = if (command.size >= 7 && command.u8(4) == 0) 65538 else 258
            if (apdu && answer > most) {
                // while it asks for more it can still find out
                if (d.u8(0) and 0x10 == 0 || next(i)?.name != "R(ACK)") react(i, "EXC-PCD-CHAIN") { it.name == "I-block" }
            }
        }
        if (emv) lengths()
    }

    /**
     * No answer to a command, and the reader did nothing before the waiting time was over. If it did, or goes on with the
     * next command, the sniffer lost the answer: that is no stimulus. Nor is the end of the capture, unless the field is
     * known to have stayed on.
     */
    private fun unanswered(i: Int, wait: Long) {
        if (frames.getOrNull(i + 1)?.response == true) return
        val f = next(i)
        val seen = f?.start ?: endAfter(i)
        if (seen == null) {
            if (model.field.isNotEmpty() && model.end - frames[i].end > LONGEST_WAIT) stimuli += Stimulus(i, "EXC-PCD-FWT", Reaction.NONE)
        } else if (seen - frames[i].end >= wait) {
            val same = f != null && f.data.contentEquals(frames[i].data)
            if (f != null && goesOn(f) && !same) return
            stimuli += Stimulus(i, "EXC-PCD-FWT", if (f?.crc == CrcState.BAD) Reaction.UNCLEAR else Reaction.REFUSED)
        }
    }

    /** With an extension that the reader has granted in this frame */
    private fun waiting(asked: Frame, fwt: Long): Long {
        if (asked.name != "S(WTX)") return fwt
        val times = asked.data.u8(asked.data.size - 3) and 0x3F
        return minOf(fwt * maxOf(1, times), LONGEST_WAIT)
    }

    private fun waitingTime(fwi: Int) = WAIT_UNIT shl if (fwi == 15) 4 else fwi

    private fun atsFwi(d: ByteArray): Int {
        if (d.size < 4) return 4
        val at = if (d.u8(1) and 0x10 != 0) 3 else 2
        return if (d.u8(1) and 0x20 != 0 && at < d.size - 2) d.u8(at) ushr 4 else 4
    }

    /** The check byte is wrong, or the answer is too short or too long */
    private fun uid(i: Int, d: ByteArray) {
        // the sniffer can put one more byte behind a good answer, or lose some
        if (d.size in 5..6 && d.u8(0) xor d.u8(1) xor d.u8(2) xor d.u8(3) == d.u8(4)) return
        val n = minOf(5, d.size)
        val after = next(i)
        // several cards at once: the reader takes them apart, that is no fault
        val same = after != null && after.name == "SELECT" && (0 until n).all { after.data.u8(2 + it) == d.u8(it) }
        if (after?.name == "SELECT" && !same || after?.name == "ANTICOLLISION command" && after.data.u8(1) != 0x20) return
        react(i, "EXC-PCD-UID", ambiguous = d.size < 5) { it.name == "SELECT" }
    }

    /** Objects in an answer that end behind its last byte, or lie too deep in each other */
    private fun lengths() {
        for (row in model.apdus) {
            val a = row.apdu
            if (!a.response || a.native >= 0 || row.text.error || a.data.size < 4 || a.data.u8(0) !in setOf(0x6F, 0x70, 0x77)) continue
            if (Tlv.parse(a.data.copyOf(a.data.size - 2)) != null) continue
            val at = frames.indexOfFirst { it.number == a.frames.last }
            if (at >= 0) stimuli += Stimulus(at, LENGTHS, Reaction.UNCLEAR)
        }
    }

    /** Values of the ATS that are kept for later versions: the reader has to replace them */
    private fun reserved(d: ByteArray): Boolean {
        val t0 = d.u8(1)
        if (d.size < 4) return false
        val at = if (t0 and 0x10 != 0) 3 else 2
        val tb = if (t0 and 0x20 != 0 && at < d.size - 2) d.u8(at) else 0
        return t0 and 0x0F > 12 || tb ushr 4 == 15 || tb and 0x0F == 15
    }

    // ---- what the reader did then ----

    private fun react(i: Int, id: String, ambiguous: Boolean = false, accepts: (Frame) -> Boolean) {
        val f = next(i)
        val asked = before(i)
        val reaction = when {
            f == null -> if (endAfter(i) != null) Reaction.REFUSED else Reaction.NONE
            // the same once more
            asked != null && f.data.contentEquals(asked.data) -> Reaction.REFUSED
            f.crc == CrcState.BAD -> Reaction.UNCLEAR
            accepts(f) -> Reaction.ACCEPTED
            f.name in POLLS || f.name in STOPS -> Reaction.REFUSED
            else -> Reaction.UNCLEAR
        }
        stimuli += Stimulus(i, id, reaction, ambiguous)
    }

    /** The next command, or an R(ACK) for the block */
    private fun goesOn(f: Frame) = f.name == "I-block" || f.name == "R(ACK)"

    /** SEL of a level after the one asked for, also of those that do not exist */
    private fun nextLevel(f: Frame, asked: Frame): Boolean {
        val sel = f.data.u8(0)
        return f.data.size >= 2 && f.data.u8(1) in 0x20..0x70 && sel in 0x95..0x9F && sel and 1 == 1 && sel > asked.data.u8(0)
    }

    /** Whole, but for a level that does not exist: EXC-PCD-CASCADE tells that */
    private fun beyondLevels(f: Frame) = f.data.size == 2 && f.data.u8(1) == 0x20 && f.data.u8(0) in setOf(0x99, 0x9B, 0x9D, 0x9F)

    private fun isBlock(f: Frame) = f.name == "I-block" || f.name.startsWith("R(") || f.name.startsWith("S(")

    private fun numbered(f: Frame) = f.crc == CrcState.OK && (f.name == "I-block" || f.name.startsWith("R("))

    private fun before(i: Int) = frames.getOrNull(i - 1)?.takeIf { !it.response && it.data.isNotEmpty() }

    private fun endAfter(i: Int): Long? = ends.firstOrNull { it >= frames[i].end }

    /** What the reader sent next, null if the session ended first or nothing came */
    private fun next(i: Int): Frame? {
        val f = (i + 1 until frames.size).firstOrNull { !frames[it].response }?.let { frames[it] } ?: return null
        val end = endAfter(i)
        return if (end != null && end < f.start) null else f
    }

    // ---- crash and overflow, for all of them ----

    private fun alive(): Case {
        var silent = 0
        var stalled = 0
        var longest = 0L
        val at = stimuli.map { it.at }.distinct()
        for (i in at) {
            val from = frames[i].end
            val seen = next(i)?.start ?: endAfter(i)
            val pause = (seen ?: model.end) - from
            if (seen != null) longest = maxOf(longest, pause)
            // the field is known to have been on all the time: otherwise `endAfter` had found it
            if (model.field.isNotEmpty() && pause > LONGEST_WAIT) stalled++ else if (seen == null) silent++
        }
        val verdict = if (stalled > 0) Verdict.FAIL else if (silent > 0) Verdict.NOT_OBSERVED else Verdict.PASS
        val detail = when (verdict) {
            Verdict.FAIL -> "the field stayed on but nothing came for over 5 s after $stalled of ${at.size} abnormal answers"
            Verdict.PASS -> "it went on after all ${at.size} abnormal answers, after ${Timeline.length(longest.toDouble())} at most"
            else -> "nothing after $silent of ${at.size} abnormal answers: the capture ended there, or the reader hangs. Look at the reader"
        }
        return Case("EXC-PCD-ALIVE", "Reader goes on after an abnormal answer (no crash or hang)", verdict, detail)
    }

    private fun sound(): Case {
        var fsc = Int.MAX_VALUE
        var active = false          // since an abnormal answer, until the next poll
        var total = 0
        var bad = 0
        val at = stimuli.map { it.at }.toSet()
        for ((i, f) in frames.withIndex()) {
            if (f.response) {
                if (i in at) active = true
                if (f.crc == CrcState.OK && f.name == "ATS") fsc = if (f.data.size >= 4) frameSize(f.data.u8(1) and 0x0F) else 32
                if (f.crc == CrcState.OK && f.name == "ATQB" && f.data.size >= 14) fsc = frameSize(f.data.u8(10) ushr 4)
                continue
            }
            if (!active) continue
            total++
            if (f.crc == CrcState.BAD || f.parityErrors.isNotEmpty() || f.name.isEmpty() && f.crc != CrcState.OK && !beyondLevels(f) || f.data.size > fsc) bad++
            if (f.name in POLLS) active = false
        }
        val verdict = if (bad > 0) Verdict.FAIL else if (total > 0) Verdict.PASS else Verdict.NOT_OBSERVED
        val detail = if (total == 0) "the reader sent no more frames in that session" else "$bad of $total reader frames damaged or too long"
        return Case("EXC-PCD-SOUND", "Reader's own frames stay intact after an abnormal answer (no overflow visible)", verdict, detail)
    }

    private fun inf(d: ByteArray): ByteArray {
        val header = 1 + (d.u8(0) ushr 3 and 1) + (d.u8(0) ushr 2 and 1)
        return if (d.size >= header + 2) d.copyOfRange(header, d.size - 2) else ByteArray(0)
    }

    companion object {
        /** The longest that a reader waits for a card, FWI 14 */
        const val LONGEST_WAIT = 4096L shl 14
        private const val WAIT_UNIT = 4096L
        /** What EMV lets a reader wait beyond the waiting time, 30 ms. ISO/IEC 14443-4 has no upper limit */
        private const val GRACE = 49152L + 357984L
        /** The most that the firmware logs of a frame */
        private const val SNIFFED = 256
        private const val RESERVED = "reserved ATS values"
        private const val LENGTHS = "TLV lengths"
        private val POLLS = setOf("REQA", "WUPA", "REQB", "WUPB")
        private val STOPS = setOf("R(NAK)", "S(DESELECT)", "HLTA", "HLTB", "RATS", "ATTRIB", "SELECT", "ANTICOLLISION command", "Slot-MARKER")

        val TITLES = linkedMapOf(
            "EXC-PCD-UID" to "Reader refuses a UID with a wrong check byte or length",
            "EXC-PCD-SAK" to "Reader refuses a SAK that is too long",
            "EXC-PCD-CASCADE" to "Reader stops when the card asks for a fourth UID level",
            "EXC-PCD-ATS" to "Reader refuses an ATS whose length is wrong",
            "EXC-PCD-ATQB" to "Reader refuses an ATQB whose length is wrong",
            "EXC-PCD-OVERLONG" to "Reader refuses a block longer than the size it announced",
            "EXC-PCD-PCB" to "Reader refuses a block that a card may not send",
            "EXC-PCD-CRC" to "Reader refuses a block with a wrong checksum",
            "EXC-PCD-BLOCKNUM" to "Reader refuses a block with the wrong number",
            "EXC-PCD-WTXM" to "Reader refuses a waiting-time extension of 0 or over 59",
            "EXC-PCD-FWT" to "Reader gives up on a card that does not answer in its waiting time",
            "EXC-PCD-CHAIN" to "Reader refuses a chained answer longer than any APDU",
        )
    }
}
