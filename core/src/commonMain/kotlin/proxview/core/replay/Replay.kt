package proxview.core.replay

import proxview.core.apdu.Apdu
import proxview.core.live.ApduRow
import proxview.core.trace.CardType
import proxview.core.trace.CrcState
import proxview.core.trace.Frame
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
 * How to bring the card up before the exchanges: enough for the firmware to answer the reader's activation itself. From
 * the capture, so a replay needs nothing but the script. For type A the UID, the SAK and the ATS; for type B the ATQB.
 */
class ReplayActivation(val type: CardType, val uid: ByteArray, val sak: Int, val ats: ByteArray, val atqb: ByteArray)

/** A whole replay: how to come up as the card, then the exchanges. */
class ReplayScript(val activation: ReplayActivation?, val steps: List<ReplayStep>)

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

    /** The activation and the exchanges together, from the frames and APDUs of a capture. */
    fun scriptOf(frames: List<Frame>, apdus: List<Apdu>): ReplayScript = ReplayScript(activationOf(frames, apdus), of(apdus))

    /** What the firmware needs to answer the reader's activation, read out of the capture. Null if it never activated. */
    fun activationOf(frames: List<Frame>, apdus: List<Apdu>): ReplayActivation? {
        val type = apdus.firstOrNull()?.type ?: frames.firstOrNull { it.name == "ATS" || it.name == "ATQB" }?.type ?: return null
        if (type == CardType.F) return null
        fun body(name: String) = frames.lastOrNull { it.name == name && it.crc != CrcState.BAD }?.let { it.data.copyOfRange(0, maxOf(0, it.data.size - 2)) } ?: ByteArray(0)
        if (type == CardType.B) {
            val atqb = body("ATQB")
            if (atqb.isEmpty()) return null
            return ReplayActivation(CardType.B, atqb.copyOfRange(1, minOf(5, atqb.size)), 0, ByteArray(0), atqb)
        }
        // type A: put the UID together from the anticollision answers, level by level. A capture can hold more than
        // one activation, so reset at each poll and keep the UID of the last card that was fully selected (its SAK came).
        val cur = ArrayList<Byte>()
        var uid = ByteArray(0)
        for (f in frames) when {
            f.name in setOf("REQA", "WUPA") -> cur.clear()
            f.name == "ANTICOLLISION response" && f.data.size == 5 ->
                if (f.data.u8(0) == 0x88) for (i in 1..3) cur += f.data[i] else for (i in 0..3) cur += f.data[i]
            f.name == "SAK" && f.crc != CrcState.BAD -> if (f.data.u8(0) and 0x04 == 0) { uid = cur.toByteArray(); cur.clear() }
        }
        val sak = frames.lastOrNull { it.name == "SAK" && it.crc != CrcState.BAD && it.data.u8(0) and 0x04 == 0 }?.data?.u8(0) ?: 0
        return ReplayActivation(CardType.A, uid, sak, body("ATS"), ByteArray(0))
    }

    /**
     * The script as bytes a host can store and stream: a header, then each step as type, gap, and the two frames with
     * their lengths. Little endian, the way the firmware reads the gap.
     */
    /** A script with no activation, for a host that only streams the exchanges. */
    fun encode(steps: List<ReplayStep>): ByteArray = encode(ReplayScript(null, steps))

    /**
     * The script as bytes a host can store and stream: the header and version, the activation, then each step as type,
     * gap and the two frames with their lengths. Little endian, the way the firmware reads the gap.
     */
    fun encode(script: ReplayScript): ByteArray {
        val out = ArrayList<Byte>(64)
        for (b in MAGIC) out += b
        out += VERSION.toByte()
        val a = script.activation
        if (a == null) out += 0 else {
            out += 1
            out += typeByte(a.type)
            frame(out, a.uid)
            out += a.sak.toByte()
            frame(out, a.ats)
            frame(out, a.atqb)
        }
        for (s in script.steps) {
            out += typeByte(s.type)
            u32(out, s.gapFc)
            frame(out, s.command)
            frame(out, s.answer)
        }
        return out.toByteArray()
    }

    /** Reads back what encode wrote, or null if it is not a script. */
    fun decode(d: ByteArray): ReplayScript? {
        if (d.size < MAGIC.size + 1) return null
        for (i in MAGIC.indices) if (d.u8(i) != MAGIC[i].toInt() and 0xFF) return null
        var p = MAGIC.size
        val version = d.u8(p++)
        if (version < 1 || version > VERSION) return null
        var activation: ReplayActivation? = null
        if (version >= 2) {
            if (p >= d.size) return null
            if (d.u8(p++) == 1) {
                val type = type(d.getOrNull(p)?.toInt() ?: return null) ?: return null; p++
                val uid = getFrame(d, p) ?: return null; p += 2 + uid.size
                if (p >= d.size) return null
                val sak = d.u8(p++)
                val ats = getFrame(d, p) ?: return null; p += 2 + ats.size
                val atqb = getFrame(d, p) ?: return null; p += 2 + atqb.size
                activation = ReplayActivation(type, uid, sak, ats, atqb)
            }
        }
        val steps = ArrayList<ReplayStep>()
        while (p < d.size) {
            if (p + 7 > d.size) return null
            val type = type(d.u8(p++)) ?: return null
            val gap = getU32(d, p); p += 4
            val cmd = getFrame(d, p) ?: return null; p += 2 + cmd.size
            val ans = getFrame(d, p) ?: return null; p += 2 + ans.size
            steps += ReplayStep(type, cmd, ans, gap)
        }
        return ReplayScript(activation, steps)
    }

    private fun typeByte(t: CardType) = when (t) { CardType.A -> 0; CardType.B -> 1; CardType.F -> 2 }.toByte()
    private fun type(b: Int) = when (b) { 0 -> CardType.A; 1 -> CardType.B; 2 -> CardType.F; else -> null }

    private fun u32(out: ArrayList<Byte>, v: Long) {
        out += v.toByte(); out += (v ushr 8).toByte(); out += (v ushr 16).toByte(); out += (v ushr 24).toByte()
    }

    private fun getU32(d: ByteArray, at: Int): Long =
        d.u8(at).toLong() or (d.u8(at + 1).toLong() shl 8) or (d.u8(at + 2).toLong() shl 16) or (d.u8(at + 3).toLong() shl 24)

    private fun frame(out: ArrayList<Byte>, f: ByteArray) {
        out += f.size.toByte(); out += (f.size ushr 8).toByte()
        for (b in f) out += b
    }

    private fun getFrame(d: ByteArray, at: Int): ByteArray? {
        if (at + 2 > d.size) return null
        val n = d.u8(at) or (d.u8(at + 1) shl 8)
        if (at + 2 + n > d.size) return null
        return d.copyOfRange(at + 2, at + 2 + n)
    }

    private val MAGIC = byteArrayOf('R'.code.toByte(), 'P'.code.toByte(), 'L'.code.toByte(), 'Y'.code.toByte())
    private const val VERSION = 2
}
