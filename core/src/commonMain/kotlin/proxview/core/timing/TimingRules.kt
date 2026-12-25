package proxview.core.timing

import proxview.core.trace.CardType
import proxview.core.trace.CrcState
import proxview.core.trace.Frame
import proxview.core.trace.u8

enum class Standard(val label: String) { ISO("ISO/IEC 14443"), EMV("EMV") }

/**
 * Where a frame was allowed to start. Times are carrier periods from the start of the capture, `to` is null when there
 * is no upper limit. `start` is when it did start.
 */
class TimingWindow(
    val standard: Standard,
    val rule: String,
    val after: Long,
    val from: Long,
    val to: Long?,
    val start: Long,
    /** Within the limits, with the tolerance of the measurement */
    val met: Boolean,
) {
    fun text(): String {
        fun us(t: Long) = (Frame.tenths(t - after) / 10.0).toString()
        val range = if (to == null) "${us(from)} us or more" else "${us(from)} to ${us(to)} us"
        return "${standard.label}: $rule, ${us(start)} us, allowed $range"
    }
}

/**
 * The frame delay and waiting times of ISO/IEC 14443-3 and -4 and of EMV Contactless Level 1, with what the card asked for
 * in its ATS, ATQB and S(WTX). The same limits as `trace check` of the desktop client. Nothing is said about a wait in which a
 * frame was lost or damaged.
 */
class TimingRules {
    private var q: Frame? = null            // the reader's last frame, and the card's answer to it
    private var a: Frame? = null
    private var heard = false               // something of the card that is no whole answer
    private var active = false
    private var fast = false                // above 106 kbit/s
    private var wantFast = false
    private var cardRate = 0                // 0 = 106, 1 = 212, ...
    private var wantCardRate = 0
    private var fwt = 65536L
    private var wtx = 1L
    private var sfgt = 0L
    private var sfgtEmv = 0L
    private var sfgtLater = 0L to 0L        // of the ATQB, counts from the answer to ATTRIB
    private var tr2 = 1792L
    private var shortTr = false             // ATTRIB allowed a shorter TR0 or TR1

    fun next(f: Frame): List<TimingWindow> {
        if (f.type == CardType.F) {
            q = null
            a = null
            return emptyList()
        }
        val out = ArrayList<TimingWindow>(2)
        if (f.response) {
            // two answers in a row: the reader's frame between them is missing
            if (a == null) q?.let { card(f, it, out) }
            // a fragment before an answer is no answer
            if (f.name.isNotEmpty() || f.crc == CrcState.OK) {
                if (f.crc != CrcState.BAD) contents(f)
                a = f
                wtx = 1
            } else {
                heard = true
            }
        } else if (active && f.name.isEmpty() && f.crc != CrcState.OK) {
            // noise, or what the sniffer took for the reader
            heard = true
        } else {
            reader(f, out)
            q = f
            a = null
            heard = false
        }
        return out
    }

    private fun MutableList<TimingWindow>.put(s: Standard, rule: String, after: Long, min: Long, max: Long?, start: Long, tol: Long) {
        val gap = start - after
        this += TimingWindow(s, rule, after, after + min, max?.let { after + it }, start, gap + tol >= min && (max == null || gap <= max + tol))
    }

    private fun MutableList<TimingWindow>.both(rule: String, after: Long, min: Long, max: Long?, start: Long, tol: Long) {
        put(Standard.ISO, rule, after, min, max, start, tol)
        put(Standard.EMV, rule, after, min, max, start, tol)
    }

    private fun tolerance(f: Frame) = if (fast) TOL_FAST else if (f.type == CardType.B) TOL_B else TOL_A

    private fun card(x: Frame, q: Frame, out: MutableList<TimingWindow>) {
        // an answer cannot begin before the command ends: such times are not of the air
        if (q.name == "HLTA" || x.name.isEmpty() || x.start + TOL_FAST < q.end) return
        val limit = when {
            q.name == "S(DESELECT)" || (x.name == "ATS") -> 65536L
            active || x.name == "ATTRIB response" -> fwt * wtx
            else -> null
        }
        if (x.type == CardType.B) {
            val max = if (x.name == "ATQB") 7296L else limit
            out.both("card answers", q.end, if (shortTr) 0 else 2304, max, x.start, tolerance(x))
            return
        }
        // (n * 128 + 84) periods from the last pause after a 1, + 20 after a 0
        val first = if (fast) 0L else 9 * 128L + if (lastBit(q)) 84 else 20
        if (!fast && x.name in FIXED) {
            out.both("card answers, n = 9", q.end, first, first + 5, x.start, TOL_A)
        } else {
            out.both("card answers", q.end, first, limit, x.start, tolerance(x))
        }
    }

    private fun lastBit(f: Frame): Boolean {
        val b = f.data.u8(f.data.size - 1)
        return if (f.bits == 7) b and 0x40 != 0 else b.countOneBits() and 1 == 0       // the parity bit
    }

    // the times of the standards count from the last modulation, not from the end of the frame
    private fun cardEnd(f: Frame) = f.end - when {
        f.type == CardType.B -> 1280L shr cardRate
        cardRate == 0 -> if (lastBit(f)) 128 else 64
        else -> 0
    }

    private fun reader(x: Frame, out: MutableList<TimingWindow>) {
        val q = q
        val a = a
        if (x.name in POLLS) {
            if (q != null) {
                val again = a == null && q.name == x.name
                val b = x.type == CardType.B
                if (again && !b) out.put(Standard.ISO, "next poll, from start to start", q.start, 7000, null, x.start, TOL_A)
                val need = if (!again) 69156L else if (b) 7680L else 40680L
                out.put(Standard.EMV, "guard time before a poll", maxOf(q.end, a?.end ?: 0), need, null, x.start, TOL_B)
            }
            active = false
            fast = false
            wantFast = false
            cardRate = 0
            wantCardRate = 0
            fwt = 65536
            wtx = 1
            sfgt = 0
            sfgtEmv = 0
            tr2 = 1792
            shortTr = false
            return
        }
        if (a != null) {
            val iso = maxOf(if (x.type == CardType.B) tr2 else 1172L, sfgt)
            val rule = if (sfgtEmv > 0) "reader goes on, start-up guard time" else "reader goes on"
            out.put(Standard.ISO, rule, cardEnd(a), iso, null, x.start, tolerance(x))
            out.put(Standard.EMV, rule, cardEnd(a), maxOf(6780L, sfgtEmv), null, x.start, tolerance(x))
            sfgt = 0
            sfgtEmv = 0
        } else if (q != null && !heard && q.name != "HLTA" && (active || q.name == "RATS" || q.name == "ATTRIB") && x.name != "HLTA") {
            val act = q.name == "RATS" || q.name == "PPS"
            val iso = if (act || q.name == "S(DESELECT)") 65536L else fwt * wtx
            val emv = if (act) 71680L else iso + 49152
            out.put(Standard.ISO, "reader gives up on the answer", q.end, iso, null, x.start, TOL_FAST)
            out.put(Standard.EMV, "reader gives up on the answer", q.end, emv, emv + 357984, x.start, TOL_FAST)
        }
        when (x.name) {
            "PPS" -> if (x.data.size == 5) rates(x.data.u8(2) and 3, x.data.u8(2) ushr 2 and 3)
            "ATTRIB" -> {
                rates(x.data.u8(6) ushr 4 and 3, x.data.u8(6) ushr 6)
                shortTr = x.data.u8(5) and 0xF0 != 0
            }
            "S(WTX)" -> wtx = maxOf(1, minOf((x.data.u8(x.data.size - 3) and 0x3F).toLong(), (4096L shl 14) / fwt))
        }
    }

    private fun contents(x: Frame) {
        val d = x.data
        when (x.name) {
            "ATS" -> {
                var tb = 0x40
                if (d.size > 3) {
                    val t0 = d.u8(1)
                    val at = if (t0 and 0x10 != 0) 3 else 2
                    if (t0 and 0x20 != 0 && at < d.size - 2) tb = d.u8(at)
                }
                waiting(tb ushr 4, tb and 0x0F)
                active = true
            }
            "ATQB" -> if (d.size >= 14 && d.u8(0) == 0x50) {
                waiting(d.u8(11) ushr 4, if (d.size == 15) d.u8(12) ushr 4 else 0)
                sfgtLater = sfgt to sfgtEmv
                sfgt = 0
                sfgtEmv = 0
                tr2 = TR2[d.u8(10) ushr 1 and 3]
            }
            "ATTRIB response" -> {
                active = true
                changeRate()
                sfgt = sfgtLater.first
                sfgtEmv = sfgtLater.second
            }
            "PPS response" -> changeRate()
        }
    }

    private fun rates(reader: Int, card: Int) {
        wantFast = reader != 0 || card != 0
        wantCardRate = card
    }

    private fun changeRate() {
        fast = wantFast
        cardRate = wantCardRate
    }

    private fun waiting(fwi: Int, sfgi: Int) {
        fwt = 4096L shl if (fwi == 15) 4 else fwi
        sfgt = if (sfgi == 0 || sfgi == 15) 0 else 4096L shl sfgi
        sfgtEmv = if (sfgt == 0L) 0 else sfgt + (384L shl sfgi)
    }

    private companion object {
        // recordings of real cards have the answers up to 32 late, the next place for one is 128 away
        const val TOL_A = 34L
        const val TOL_B = 64L
        const val TOL_FAST = 160L
        val TR2 = longArrayOf(1792, 3328, 5376, 9472)
        val FIXED = setOf("ATQA", "ANTICOLLISION response", "SAK")
        val POLLS = setOf("REQA", "WUPA", "REQB", "WUPB")
    }
}
