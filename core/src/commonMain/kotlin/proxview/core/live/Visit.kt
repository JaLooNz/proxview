package proxview.core.live

import proxview.core.apdu.Kernels
import proxview.core.apdu.Tlv
import proxview.core.trace.CardType
import proxview.core.trace.CrcState
import proxview.core.trace.Frame
import proxview.core.trace.hex
import proxview.core.trace.u8
import proxview.core.trace.unhex

/**
 * A card at the reader, from its first answer to a poll until it goes or another one comes. `id`: UID, PUPI or IDm, empty if the
 * capture does not have it. `random`: another one at every visit, by the rules for such numbers.
 */
data class Visit(
    val key: Int,
    val type: CardType,
    val id: String,
    val random: Boolean,
    val start: Long,
    val end: Long,
    /** How often it was activated, more than once with a reader that looks whether it is still there */
    val activations: Int = 1,
    val frames: Int = 0,
    val apdus: Int = 0,
    val crcErrors: Int = 0,
    val outsideLimits: Int = 0,
    /** Commands that the card refused */
    val refused: Int = 0,
    val applications: List<Application> = emptyList(),
    /** What an EMV card decided, empty if it did not */
    val decision: String = "",
) {
    /** `label`: what the card calls it */
    data class Application(val aid: String, val label: String)
}

/** Puts the frames and APDUs into visits. The last one of `out` changes while it goes on. */
internal class VisitRules(private val out: MutableList<Visit>) {
    private var nextKey = 0

    // an activation that has not said yet which card it is
    private var pending = false
    private var type = CardType.A
    private var start = 0L
    private var frames = 0
    private var crcErrors = 0
    private var outside = 0
    private var id = ""

    private var running = false
    private var fieldWentOff = false
    private var asked: ByteArray? = null        // the application of a SELECT
    private var cryptogram = false              // GENERATE AC was the last command

    /** `answered`: a poll with its answer behind it, those without never come here */
    fun frame(f: Frame, late: Boolean) {
        if (!f.response && (f.name in POLLS || f.type == CardType.F && f.name == "POLLING")) {
            pending = true
            type = f.type
            start = f.start
            frames = 0
            crcErrors = 0
            outside = 0
            id = ""
        }
        val bad = f.crc == CrcState.BAD
        if (!pending) {
            if (running) change { it.copy(end = maxOf(it.end, f.end), frames = it.frames + 1, crcErrors = it.crcErrors + if (bad) 1 else 0, outsideLimits = it.outsideLimits + if (late) 1 else 0) }
            return
        }
        frames++
        if (bad) crcErrors++
        if (late) outside++
        if (bad) return
        val d = f.data
        when (f.name) {
            // 88: more of it comes at the next level
            "SELECT" -> if (d.size >= 7) id += if (d.u8(2) == 0x88) d.hex("", 3, 6) else d.hex("", 2, 6)
            "SAK" -> if (d.u8(0) and 0x04 == 0) known(f, id.length == 8 && id.startsWith("08"))
            "ATQB" -> if (d.size >= 5) {
                id = d.hex("", 1, 5)
                known(f, id.startsWith("08"))
            }
            "POLLING RES" -> if (d.size >= 12) {
                id = d.hex("", 4, 12)
                known(f, false)
            }
            // the reader left the selection out, or it is not in the capture
            "ATS", "ATTRIB response" -> known(f, false)
        }
    }

    private fun known(f: Frame, random: Boolean) {
        pending = false
        val last = out.lastOrNull()
        val same = running && last != null && last.type == type && last.id == id && id.isNotEmpty() && !(fieldWentOff && random) && start - last.end < SAME
        fieldWentOff = false
        if (same) {
            change { it.copy(end = maxOf(it.end, f.end), activations = it.activations + 1, frames = it.frames + frames, crcErrors = it.crcErrors + crcErrors, outsideLimits = it.outsideLimits + outside) }
        } else {
            running = true
            asked = null
            out += Visit(nextKey++, type, id, random, start, maxOf(start, f.end), frames = frames, crcErrors = crcErrors, outsideLimits = outside)
        }
    }

    fun apdu(row: ApduRow) {
        val a = row.apdu
        if (pending || !running) {
            // the capture began in the middle of it
            if (running && pending) return
            pending = false
            running = true
            out += Visit(nextKey++, a.type, "", false, a.start, maxOf(a.start, a.end))
        }
        val d = a.data
        if (!a.response) {
            asked = if (d.size > 5 && d.u8(1) == 0xA4 && d.u8(2) == 4 && d.u8(0) and 0x0C == 0 && 5 + d.u8(4) <= d.size) d.copyOfRange(5, 5 + d.u8(4)) else null
            cryptogram = d.size > 1 && d.u8(0) and 0x80 != 0 && d.u8(1) == 0xAE
            change { it.copy(end = maxOf(it.end, a.end), apdus = it.apdus + 1) }
            return
        }
        change { v ->
            var n = v.copy(end = maxOf(v.end, a.end), refused = v.refused + if (row.text.error) 1 else 0)
            val body = if (d.size > 2) d.copyOfRange(0, d.size - 2) else ByteArray(0)
            val tags = Tlv.parse(body).orEmpty()
            asked?.takeIf { !row.text.error }?.let { aid ->
                // the directory of the applications is none
                if (!aid.decodeToString().endsWith("PAY.SYS.DDF01")) {
                    // the card tells the whole name of what it took
                    val name = find(tags, 0x84)?.value?.takeIf { it.isNotEmpty() } ?: aid
                    val app = Visit.Application(name.hex(""), text(find(tags, 0x50)?.value))
                    if (n.applications.none { it.aid == app.aid }) n = n.copy(applications = n.applications + app)
                }
            }
            // with its tag, or first in the format without tags
            val info = find(tags, 0x9F27)?.value?.takeIf { it.size == 1 } ?: tags.singleOrNull()?.takeIf { cryptogram && it.tag == 0x80 && it.value.size >= 11 }?.value
            info?.let { n = n.copy(decision = DECISIONS[it.u8(0) ushr 6]) }
            // kernels 3 and 7 take it from the issuer application data if it is not there
            if (info == null && find(tags, 0x9F26) != null) find(tags, 0x9F10)?.value?.let { data ->
                val kernel = n.applications.lastOrNull()?.aid?.let { Kernels.of(it.unhex()) } ?: 0
                Kernels.decision(kernel, data).takeIf { it >= 0 }?.let { n = n.copy(decision = DECISIONS[it]) }
            }
            n
        }
        asked = null
    }

    fun fieldOff() {
        fieldWentOff = true
        pending = false
    }

    private fun change(f: (Visit) -> Visit) {
        val i = out.lastIndex
        if (i >= 0) out[i] = f(out[i])
    }

    private fun find(tags: List<Tlv>, tag: Int): Tlv? = tags.firstNotNullOfOrNull { if (it.tag == tag) it else find(it.children, tag) }

    private fun text(d: ByteArray?) = if (d != null && d.all { it in 0x20..0x7E }) d.decodeToString().trim() else ""

    private companion object {
        val POLLS = setOf("REQA", "WUPA", "REQB", "WUPB")
        const val SAME = 13_560_000L            // 1 s

        /** Cryptogram information data */
        val DECISIONS = listOf("Declined by the card", "Approved offline", "Online approval asked for", "")
    }
}
