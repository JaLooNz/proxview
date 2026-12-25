package proxview.core.timing

import proxview.core.trace.CardType
import proxview.core.trace.Frame

/**
 * How long the reader's field was off, and on before the first command. ISO/IEC 14443-3: a card is off 5 ms after the
 * field, and takes a command 5 ms after it came. EMV Contactless Level 1: a reset is 5.1 to 10 ms, a power-off 15 ms or
 * more, and the reader waits for 5.1 to 10 ms before it polls. While it polls it can suspend the field for 5.1 to 30 ms.
 */
class FieldRules {
    private var offAt: Long? = null
    private var onAt: Long? = null
    private var polling = true              // no card has answered since the last polling command

    /** The field came or went. The limits are for the time that it was off, null at its beginning. */
    fun turn(on: Boolean, at: Long): List<TimingWindow> {
        if (!on) {
            offAt = at
            onAt = null
            return emptyList()
        }
        onAt = at
        val off = offAt ?: return emptyList()
        offAt = null
        val time = at - off
        return listOf(
            window(Standard.ISO, "field off", off, 5 * MS, null, at),
            when {
                time <= RESET_MAX + TOLERANCE -> window(Standard.EMV, "field off, reset", off, RESET_MIN, RESET_MAX, at)
                // too long for a reset, too short for a power-off: right only between two rounds of polling
                polling && time < POWER_OFF -> window(Standard.EMV, "field off, suspend", off, RESET_MIN, SUSPEND_MAX, at)
                else -> window(Standard.EMV, "field off, power-off", off, POWER_OFF, null, at)
            },
        )
    }

    /** Limits of the first command since the field came, empty for all others. */
    fun next(f: Frame): List<TimingWindow> {
        if (f.response) polling = false else if (f.type == CardType.F || f.name in POLLS) polling = true
        val on = onAt ?: return emptyList()
        // one that began before is not the first
        if (f.start < on) return emptyList()
        onAt = null
        if (f.response || f.type == CardType.F) return emptyList()
        return listOf(
            window(Standard.ISO, "first command after the field came", on, 5 * MS, null, f.start),
            window(Standard.EMV, "first command after the field came", on, RESET_MIN, RESET_MAX, f.start),
        )
    }

    private fun window(s: Standard, rule: String, after: Long, min: Long, max: Long?, start: Long): TimingWindow {
        val gap = start - after
        return TimingWindow(s, rule, after, after + min, max?.let { after + it }, start, gap + TOLERANCE >= min && (max == null || gap <= max + TOLERANCE))
    }

    private companion object {
        const val MS = 13560L
        const val RESET_MIN = 69156L    // 5.1 ms
        const val RESET_MAX = 10 * MS
        const val SUSPEND_MAX = 30 * MS
        const val POWER_OFF = 15 * MS
        const val TOLERANCE = 2034L     // 0.15 ms, of the device
        val POLLS = setOf("REQA", "WUPA", "REQB", "WUPB")
    }
}
