package proxview.core.trace

/** CRC of ISO/IEC 14443-3 and JIS X 6319-4. The two bytes come in the order in which they are sent. */
enum class Crc(private val init: Int, private val out: Int, private val msbFirst: Boolean) {
    A(0x6363, 0, false),
    B(0xFFFF, 0xFFFF, false),
    F(0, 0, true);

    fun of(data: ByteArray, from: Int = 0, to: Int = data.size): Int {
        var crc = init
        for (i in from until to) {
            val b = data[i].toInt() and 0xFF
            if (msbFirst) {
                crc = crc xor (b shl 8)
                repeat(8) { crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1 }
                crc = crc and 0xFFFF
            } else {
                crc = crc xor b
                repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0x8408 else crc ushr 1 }
            }
        }
        crc = (crc xor out) and 0xFFFF
        return if (msbFirst) crc else ((crc and 0xFF) shl 8) or (crc ushr 8)
    }

    /** True if the last two bytes of `data` are the CRC of the others. */
    fun check(data: ByteArray, from: Int = 0): Boolean {
        val n = data.size
        if (n - from < 3) return false
        return of(data, from, n - 2) == ((data[n - 2].toInt() and 0xFF) shl 8 or (data[n - 1].toInt() and 0xFF))
    }
}
