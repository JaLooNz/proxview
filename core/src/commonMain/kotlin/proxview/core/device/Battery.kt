package proxview.core.device

import proxview.core.trace.u16
import proxview.core.trace.u8

/** The battery of the wireless module, `bwm_battery_info_t` of the firmware. */
data class Battery(val percent: Int, val charging: Boolean, val full: Boolean, val fault: Boolean) {
    val low get() = percent < LOW && !charging && !full

    companion object {
        private const val LOW = 15
        private const val SIZE = 19

        /** Null without the module, or if its gauge does not answer */
        fun of(d: ByteArray): Battery? {
            if (d.size < SIZE || d.u8(0) == 0 || d.u8(1) == 0) return null
            val charge = d.u8(17)
            return Battery(d.u16(2).coerceIn(0, 100), charge == 1 || charge == 2, charge == 3, d.u8(16) != 0)
        }
    }
}
