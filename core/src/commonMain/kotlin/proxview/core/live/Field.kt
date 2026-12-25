package proxview.core.live

import proxview.core.trace.u16
import proxview.core.trace.u32

/**
 * The field of the reader came, went or made a step at `at`, carrier periods of the capture. `level`: only to compare the
 * steps of one capture. It comes from the voltage of the antenna, which depends on its place and tuning as well, so it is
 * never shown as a number.
 */
data class FieldChange(val at: Long, val on: Boolean, val level: Int) {
    companion object {
        private const val MAGIC = 0x46
        private const val SIZE = 6

        /** `sniff_field_t`, what stands behind the records of a live packet. Empty with a firmware that does not watch it */
        fun of(d: ByteArray): List<FieldChange> {
            if (d.size < 2 || d[0].toInt() != MAGIC) return emptyList()
            val n = d[1].toInt() and 0xFF
            if (2 + n * SIZE > d.size) return emptyList()
            return List(n) { i ->
                val level = d.u16(2 + i * SIZE + 4)
                FieldChange(d.u32(2 + i * SIZE), level and 0x8000 != 0, level and 0x7FFF)
            }
        }
    }
}
