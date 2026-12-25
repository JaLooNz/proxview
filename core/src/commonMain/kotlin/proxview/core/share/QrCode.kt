package proxview.core.share

/**
 * A QR code for a short address: ISO/IEC 18004 version 1 to 5, level L, byte mode, up to 106 bytes. These versions have
 * one block of error correction, which keeps this small.
 */
class QrCode private constructor(val size: Int, private val dark: BooleanArray) {
    operator fun get(x: Int, y: Int) = dark[y * size + x]

    companion object {
        private val DATA = intArrayOf(19, 34, 55, 80, 108)
        private val CHECK = intArrayOf(7, 10, 15, 20, 26)

        /** Null if the text is too long. */
        fun of(text: String): QrCode? {
            val bytes = text.encodeToByteArray()
            val v = DATA.indices.firstOrNull { bytes.size + 2 <= DATA[it] } ?: return null
            val codewords = data(bytes, DATA[v])
            return draw(17 + 4 * (v + 1), codewords + check(codewords, CHECK[v]))
        }

        private fun data(bytes: ByteArray, n: Int): IntArray {
            val bits = ArrayList<Int>()
            fun put(value: Int, count: Int) = (count - 1 downTo 0).forEach { bits += value ushr it and 1 }
            put(4, 4)
            put(bytes.size, 8)
            bytes.forEach { put(it.toInt() and 0xFF, 8) }
            put(0, 4)
            val out = IntArray(n)
            for (i in bits.indices) out[i / 8] = out[i / 8] or (bits[i] shl (7 - i % 8))
            for ((k, i) in (bytes.size + 2 until n).withIndex()) out[i] = if (k % 2 == 0) 0xEC else 0x11
            return out
        }

        private fun times(a: Int, b: Int): Int {
            var r = 0
            for (i in 7 downTo 0) {
                r = (r shl 1) xor ((r ushr 7) * 0x11D)
                r = r xor ((b ushr i and 1) * a)
            }
            return r
        }

        // Reed-Solomon
        private fun check(data: IntArray, n: Int): IntArray {
            val g = IntArray(n)
            g[n - 1] = 1
            var root = 1
            repeat(n) {
                for (j in 0 until n) {
                    g[j] = times(g[j], root)
                    if (j + 1 < n) g[j] = g[j] xor g[j + 1]
                }
                root = times(root, 2)
            }
            val r = IntArray(n)
            for (d in data) {
                val f = d xor r[0]
                r.copyInto(r, 0, 1)
                r[n - 1] = 0
                for (j in 0 until n) r[j] = r[j] xor times(g[j], f)
            }
            return r
        }

        private fun draw(size: Int, codewords: IntArray): QrCode {
            val dark = BooleanArray(size * size)
            val fixed = BooleanArray(size * size)
            fun set(x: Int, y: Int, on: Boolean) {
                if (x !in 0 until size || y !in 0 until size) return
                dark[y * size + x] = on
                fixed[y * size + x] = true
            }
            for (i in 0 until size) {
                set(6, i, i % 2 == 0)
                set(i, 6, i % 2 == 0)
            }
            fun rings(cx: Int, cy: Int, r: Int, light: Set<Int>) {
                for (dy in -r..r) for (dx in -r..r) set(cx + dx, cy + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) !in light)
            }
            rings(3, 3, 4, setOf(2, 4))
            rings(size - 4, 3, 4, setOf(2, 4))
            rings(3, size - 4, 4, setOf(2, 4))
            if (size > 21) rings(size - 7, size - 7, 2, setOf(1))

            // level L, mask 0, with their own error correction
            val format = 0b111011111000100
            fun bit(i: Int) = format ushr i and 1 != 0
            for (i in 0..5) set(8, i, bit(i))
            set(8, 7, bit(6))
            set(8, 8, bit(7))
            set(7, 8, bit(8))
            for (i in 9..14) set(14 - i, 8, bit(i))
            for (i in 0..7) set(size - 1 - i, 8, bit(i))
            for (i in 8..14) set(8, size - 15 + i, bit(i))
            set(8, size - 8, true)

            var i = 0
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                val up = (right + 1) and 2 == 0
                for (k in 0 until size) for (j in 0..1) {
                    val x = right - j
                    val y = if (up) size - 1 - k else k
                    if (fixed[y * size + x]) continue
                    val on = i < codewords.size * 8 && codewords[i / 8] ushr (7 - i % 8) and 1 != 0
                    i++
                    dark[y * size + x] = on xor ((x + y) % 2 == 0)
                }
                right -= 2
            }
            return QrCode(size, dark)
        }
    }
}
