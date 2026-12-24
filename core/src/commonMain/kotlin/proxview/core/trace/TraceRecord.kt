package proxview.core.trace

/**
 * A frame as the device stores it, `tracelog_hdr_t` of the firmware: time stamp (4 bytes), duration (2), length and
 * direction (2), the data, a parity bit for each byte.
 */
class TraceRecord(
    /** Carrier periods, 1 / 13.56 MHz, from the start of the capture. The 32 bit of the device already unwrapped */
    val start: Long,
    val duration: Int,
    val response: Boolean,
    val data: ByteArray,
    val parity: ByteArray,
) {
    /** The bytes of the device again */
    fun write(): ByteArray {
        val field = data.size or if (response) 0x8000 else 0
        val head = byteArrayOf(
            start.toByte(), (start shr 8).toByte(), (start shr 16).toByte(), (start shr 24).toByte(),
            duration.toByte(), (duration shr 8).toByte(), field.toByte(), (field shr 8).toByte(),
        )
        return head + data + parity
    }
}

/** Takes trace records apart, in pieces of any size. Keeps count of the time over the wraps of the device's 32 bits. */
class TraceParser {
    private var rest = ByteArray(0)
    private var previous = 0L
    private var wraps = 0L

    /** Bytes that wait for the end of their record. */
    val pending get() = rest.size

    fun parse(bytes: ByteArray): List<TraceRecord> {
        val d = if (rest.isEmpty()) bytes else rest + bytes
        val out = ArrayList<TraceRecord>()
        var p = 0
        while (p + HEADER <= d.size) {
            val stamp = d.u32(p)
            val duration = d.u16(p + 4)
            val field = d.u16(p + 6)
            val n = field and 0x7FFF
            // the firmware has a parity byte for each 8 bytes begun, one for an empty frame
            val np = if (n == 0) 1 else (n - 1) / 8 + 1
            if (p + HEADER + n + np > d.size) break
            if (stamp < previous && previous - stamp > 0x80000000L) wraps += 0x100000000L
            previous = stamp
            val at = p + HEADER
            if (n > 0) {
                out += TraceRecord(wraps + stamp, duration, field and 0x8000 != 0, d.copyOfRange(at, at + n), d.copyOfRange(at + n, at + n + np))
            }
            p = at + n + np
        }
        rest = d.copyOfRange(p, d.size)
        return out
    }

    private companion object {
        const val HEADER = 8
    }
}

internal fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
internal fun ByteArray.u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
internal fun ByteArray.u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)

fun ByteArray.hex(separator: String = " ", from: Int = 0, to: Int = size): String = buildString((to - from) * 3) {
    for (i in from until to) {
        if (i > from) append(separator)
        val b = u8(i)
        append(DIGITS[b ushr 4])
        append(DIGITS[b and 15])
    }
}

fun String.unhex(): ByteArray {
    val s = filterNot { it.isWhitespace() }
    require(s.length % 2 == 0) { "odd number of digits" }
    return ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

private const val DIGITS = "0123456789ABCDEF"
