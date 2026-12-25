package proxview.core.replay

import proxview.core.apdu.Apdu
import proxview.core.live.ApduRow
import proxview.core.trace.CardType
import proxview.core.trace.u8

/**
 * One step of a replay: a command the reader sent and the answer the card gave, with the gap between them. The gap is
 * the time from the end of the command to the start of the answer, in carrier periods of 13.56 MHz, the unit the
 * firmware's EmSetAnswerGap expects. A step stands for one forwarded APDU exchange of ISO/IEC 14443-4; the low layers
 * (polling, anticollision, ATS/ATTRIB) are not here, the simulated card answers those itself.
 */
class ReplayStep(val type: CardType, val command: ByteArray, val answer: ByteArray, val gapFc: Long) {
    /** The firmware reproduces a gap only above a millisecond; below it the answer keeps the frame delay of the standard. */
    val longGap get() = gapFc > ONE_MS_FC

    companion object {
        const val ONE_MS_FC = 13560L
    }
}

/**
 * Turns a captured APDU dialog into a replay script: the ordered exchanges a host streams back to the simulated card,
 * each with the recorded gap, so the card waits as the real one did. Own logic, no device needed.
 */
object Replay {

    /** From the APDUs of a capture, in the order they happened. Pairs each command with the answer that follows it. */
    fun of(apdus: List<Apdu>): List<ReplayStep> {
        val out = ArrayList<ReplayStep>()
        var command: Apdu? = null
        for (a in apdus) {
            if (a.response) {
                val c = command ?: continue
                if (c.type == a.type) out += ReplayStep(c.type, c.data, a.data, maxOf(0, a.start - c.end))
                command = null
            } else {
                command = a
            }
        }
        return out
    }

    /** The same, from the rows the user interface holds. */
    fun ofRows(rows: List<ApduRow>): List<ReplayStep> = of(rows.map { it.apdu })

    /**
     * The script as bytes a host can store and stream: a header, then each step as type, gap, and the two frames with
     * their lengths. Little endian, the way the firmware reads the gap.
     */
    fun encode(steps: List<ReplayStep>): ByteArray {
        var size = HEADER.size
        for (s in steps) size += 1 + 4 + 2 + s.command.size + 2 + s.answer.size
        val out = ByteArray(size)
        var p = 0
        for (b in HEADER) out[p++] = b
        for (s in steps) {
            out[p++] = when (s.type) { CardType.A -> 0; CardType.B -> 1; CardType.F -> 2 }.toByte()
            p = putU32(out, p, s.gapFc)
            p = putFrame(out, p, s.command)
            p = putFrame(out, p, s.answer)
        }
        return out
    }

    /** Reads back what encode wrote, or null if it is not a script. */
    fun decode(d: ByteArray): List<ReplayStep>? {
        if (d.size < HEADER.size) return null
        for (i in HEADER.indices) if (d.u8(i) != HEADER[i].toInt() and 0xFF) return null
        val out = ArrayList<ReplayStep>()
        var p = HEADER.size
        while (p < d.size) {
            if (p + 7 > d.size) return null
            val type = when (d.u8(p++)) { 0 -> CardType.A; 1 -> CardType.B; 2 -> CardType.F; else -> return null }
            val gap = getU32(d, p); p += 4
            val cmd = getFrame(d, p) ?: return null; p += 2 + cmd.size
            val ans = getFrame(d, p) ?: return null; p += 2 + ans.size
            out += ReplayStep(type, cmd, ans, gap)
        }
        return out
    }

    private fun putU32(d: ByteArray, at: Int, v: Long): Int {
        d[at] = v.toByte(); d[at + 1] = (v ushr 8).toByte(); d[at + 2] = (v ushr 16).toByte(); d[at + 3] = (v ushr 24).toByte()
        return at + 4
    }

    private fun getU32(d: ByteArray, at: Int): Long =
        d.u8(at).toLong() or (d.u8(at + 1).toLong() shl 8) or (d.u8(at + 2).toLong() shl 16) or (d.u8(at + 3).toLong() shl 24)

    private fun putFrame(d: ByteArray, at: Int, f: ByteArray): Int {
        d[at] = f.size.toByte(); d[at + 1] = (f.size ushr 8).toByte()
        f.copyInto(d, at + 2)
        return at + 2 + f.size
    }

    private fun getFrame(d: ByteArray, at: Int): ByteArray? {
        if (at + 2 > d.size) return null
        val n = d.u8(at) or (d.u8(at + 1) shl 8)
        if (at + 2 + n > d.size) return null
        return d.copyOfRange(at + 2, at + 2 + n)
    }

    private val HEADER = byteArrayOf('R'.code.toByte(), 'P'.code.toByte(), 'L'.code.toByte(), 'Y'.code.toByte(), 1)
}
