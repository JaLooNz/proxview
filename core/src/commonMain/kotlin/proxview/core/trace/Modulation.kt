package proxview.core.trace

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * How a frame was sent. It follows from the type, the side and the bit rate as the standards have it, the device does not
 * measure it for a trace. `kbit`: null if it is not known. `change`: from which bit rate to which, if this side sent the
 * frame before at another one.
 */
class Modulation(val type: CardType, val response: Boolean, val kbit: Int?, val change: Pair<Int?, Int?>? = null) {
    /** The change of the field, or of the subcarrier */
    val keying = when (type) {
        CardType.A -> if (!response) "ASK 100%" else if (fast) "BPSK" else "OOK"
        CardType.B -> if (!response) "ASK 10%" else "BPSK"
        CardType.F -> if (!response) "ASK 10%" else "Load mod."
    }

    val coding = when (type) {
        CardType.A -> if (!response) "Modified Miller" else if (fast) "NRZ-L" else "Manchester"
        CardType.B -> "NRZ-L"
        CardType.F -> "Manchester"
    }

    /** For lists */
    val short get() = listOfNotNull(keying, shortChange ?: kbit?.let { "${it}k" }).joinToString(" ")

    val shortChange get() = change?.let { (a, b) -> "${a?.let { "${it}k" } ?: "?"} \u2192 ${b?.let { "${it}k" } ?: "?"}" }

    val longChange get() = change?.let { (a, b) ->
        "Bit rate changes: ${if (response) "card" else "reader"} from ${a ?: "an unknown one"} to ${b?.let { "$it kbit/s" } ?: "one that is not followed"}"
    }

    /** With all there is to say */
    val long: String get() {
        val how = if (response && type != CardType.F) "$keying on the 847.5 kHz subcarrier" else if (response) "load modulation without a subcarrier" else keying
        return "${type.title}, ${if (response) "card" else "reader"}: $how, $coding" + (kbit?.let { ", $it kbit/s" } ?: "")
    }

    private val fast get() = kbit != null && kbit > 106
}

/**
 * The bit rates that reader and card agree on. A capture can miss that: the length of a frame tells it as well. `exact`:
 * the lengths can be trusted. Give it every frame in order.
 */
class ModulationRules(private val exact: Boolean = true) {
    private var reader: Int? = 0            // 106 kbit/s shifted by it
    private var card: Int? = 0
    private var asked: Pair<Int, Int>? = null
    private val before = HashMap<Pair<CardType, Boolean>, Int?>()

    fun next(f: Frame): Modulation {
        val kbit = rate(f)
        val side = f.type to f.response
        val change = if (side in before && before[side] != kbit) before[side] to kbit else null
        before[side] = kbit
        return Modulation(f.type, f.response, kbit, change)
    }

    private fun rate(f: Frame): Int? {
        if (f.type == CardType.F) return (if (f.end - f.start < (48 + f.data.size * 8) * 48L) 424 else 212)
        val d = f.data
        val good = f.crc == CrcState.OK
        if (!f.response) {
            // whatever begins a new card is at 106 kbit/s again
            if (f.name in START) {
                reader = 0
                card = 0
            }
            asked = when {
                good && f.name == "PPS" && d.size == 5 -> (d.u8(2) and 3) to (d.u8(2) ushr 2 and 3)
                good && f.name == "ATTRIB" -> (d.u8(6) ushr 4 and 3) to (d.u8(6) ushr 6)
                else -> null
            }
        }
        if (exact && good && f.name !in START && !before4(f)) measured(f)?.let { m ->
            val told = if (f.response) card else reader
            // only faster than agreed on: characters of type B can have pauses between them, that looks slower than it is
            if (told == null || m > told) if (f.response) card = m else reader = m
        }
        val rate = if (f.response) card else reader
        if (f.response && good && f.name != "") {
            asked?.let { (r, c) ->
                reader = r
                card = c
            }
            asked = null
        }
        // rates agreed on in blocks are not followed
        if (f.response && good && f.name == "S(PARAMETERS)") {
            reader = null
            card = null
        }
        return rate?.let { 106 shl it }
    }

    /** Before the block protocol, and the agreement itself: always 106 kbit/s */
    private fun before4(f: Frame) = f.name in setOf("HLTA", "HLTB", "ATS", "PPS", "PPS response", "ATQB", "ATTRIB", "ATTRIB response")

    /** 106 kbit/s shifted by this, null if the frame is too short to tell. The begin and end of a card's frame are not in it */
    private fun measured(f: Frame): Int? {
        val n = f.data.size
        if (n < (if (f.response) 8 else 4)) return null
        val at106 = (if (f.type == CardType.A) n * 9 + 1 else n * 10 + 22) * 128L
        val length = f.end - f.start
        // the device has no more bits for it: put in for 106 kbit/s
        if (length <= 0 || length == at106 && at106 >= 0xFFFF) return null
        return (ln(at106.toDouble() / length) / ln(2.0)).roundToInt().takeIf { it in 0..3 }
    }

    private companion object {
        val START = setOf("REQA", "WUPA", "REQB", "WUPB", "VASUP-A", "VASUP-B", "ANTICOLLISION command", "SELECT", "RATS")
    }
}
