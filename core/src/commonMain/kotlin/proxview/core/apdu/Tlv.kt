package proxview.core.apdu

import proxview.core.trace.u8

// BER-TLV of ISO/IEC 7816-4.
/** `offset`: of the value in the data that was read */
class Tlv(val tag: Int, val value: ByteArray, val children: List<Tlv>, val offset: Int) {
    val name get() = TagNames.of(tag)

    /** `kernel`: that reads the card, 0 if not known. `scope`: the template around it, 0 for none that matters */
    fun name(kernel: Int, scope: Int) = TagNames.of(tag, kernel, scope)
    val tagHex get() = tag.toString(16).uppercase().let { if (it.length % 2 == 1) "0$it" else it }

    companion object {
        /** Null if `d` is not TLV from the first to the last byte. */
        fun parse(d: ByteArray, depth: Int = 0, base: Int = 0): List<Tlv>? {
            if (d.isEmpty() || depth > 8) return null
            val out = ArrayList<Tlv>()
            var p = 0
            while (p < d.size) {
                if (d.u8(p) == 0) {         // filler between objects
                    p++
                    continue
                }
                var tag = d.u8(p++)
                val constructed = tag and 0x20 != 0
                if (tag and 0x1F == 0x1F) {
                    var n = 0
                    do {
                        if (p >= d.size || n++ == 2) return null
                        tag = tag shl 8 or d.u8(p)
                    } while (d.u8(p++) and 0x80 != 0)
                }
                if (p >= d.size) return null
                var len = d.u8(p++)
                if (len and 0x80 != 0) {
                    val n = len and 0x7F
                    if (n !in 1..2 || p + n > d.size) return null
                    len = 0
                    repeat(n) { len = len shl 8 or d.u8(p++) }
                }
                if (p + len > d.size) return null
                val v = d.copyOfRange(p, p + len)
                p += len
                val children = if (constructed) parse(v, depth + 1, base + p - len) ?: (if (v.isEmpty()) emptyList() else return null) else emptyList()
                out += Tlv(tag, v, children, base + p - len)
            }
            return out.takeIf { it.isNotEmpty() }
        }
    }
}

/** Tags and lengths, as a card asks for data. Null if `d` is no such list. */
internal fun objectList(d: ByteArray): List<Pair<Int, Int>>? {
    val out = ArrayList<Pair<Int, Int>>()
    var p = 0
    while (p < d.size) {
        val (tag, next) = tagAt(d, p) ?: return null
        if (next >= d.size) return null
        out += tag to d.u8(next)
        p = next + 1
    }
    return out
}

/** Tags alone, one after the other. Null if `d` is no such list. */
internal fun tagList(d: ByteArray): List<Int>? {
    val out = ArrayList<Int>()
    var p = 0
    while (p < d.size) {
        val (tag, next) = tagAt(d, p) ?: return null
        out += tag
        p = next
    }
    return out
}

/** The tag and the place behind it */
private fun tagAt(d: ByteArray, at: Int): Pair<Int, Int>? {
    var p = at
    var tag = d.u8(p++)
    if (tag and 0x1F == 0x1F) do {
        if (p >= d.size || tag > 0xFFFF) return null
        tag = tag shl 8 or d.u8(p)
    } while (d.u8(p++) and 0x80 != 0)
    return tag to p
}
