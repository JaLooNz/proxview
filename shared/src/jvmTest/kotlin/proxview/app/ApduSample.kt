package proxview.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import proxview.core.trace.Crc
import proxview.core.trace.unhex

internal fun SemanticsNodeInteraction.performTouch(at: Offset) = performTouchInput { click(at) }

/** A made-up session with a payment card, the number is a test number. */
internal object ApduSample {
    private class Builder {
        var out = ByteArray(0)
        var t = 0L
        fun frame(response: Boolean, hex: String, gap: Int, crc: Boolean = true, short: Boolean = false) {
            var d = hex.unhex()
            if (crc) {
                val c = Crc.A.of(d)
                d += byteArrayOf((c shr 8).toByte(), c.toByte())
            }
            t += gap
            val duration = if (short) 1000 else (d.size * 9 + 1) * 128
            val field = d.size or if (response) 0x8000 else 0
            out += byteArrayOf(t.toByte(), (t shr 8).toByte(), (t shr 16).toByte(), (t shr 24).toByte(), duration.toByte(), (duration shr 8).toByte(), field.toByte(), (field shr 8).toByte())
            out += d
            out += ByteArray((d.size - 1) / 8 + 1) { b ->
                (0..7).sumOf { i -> if (b * 8 + i < d.size && d[b * 8 + i].countOneBits() % 2 == 0) 0x80 shr i else 0 }.toByte()
            }
            t += duration
        }
    }

    fun trace(): ByteArray = Builder().run {
        frame(false, "52", 0, crc = false, short = true)
        frame(true, "0400", 1236, crc = false)
        frame(false, "E080", 9000)
        frame(true, "0578809002", 9 * 128 + 84 + 20 * 128)
        frame(false, "0200A404000E325041592E5359532E444446303100", 90000)
        frame(true, "026F0A8408A00000000000000190" + "00", 40 * 128 + 84)
        frame(false, "0380A800000283" + "0000", 9000)
        frame(true, "0377155A0841111111111111115F24033012319F360200019000", 70 * 128 + 84)
        frame(false, "0200B2010C00", 4000)          // too early for EMV
        frame(true, "026A83", 60 * 128 + 84)
        out
    }

    /** A payment, a door card that the reader looks for three times, and one that refuses. */
    fun visits(payments: Int = 1): ByteArray = Builder().run {
        fun select(uid: String, gap: Int) {
            frame(false, "52", gap, crc = false, short = true)
            frame(true, "0400", 1236, crc = false)
            frame(false, "9370$uid" + uid.unhex().fold(0) { a, b -> a xor b.toInt() }.and(0xFF).toString(16).padStart(2, '0'), 9000)
            frame(true, "20", 1236)
        }
        fun command(hex: String, answer: String) {
            frame(false, hex, 9000)
            frame(true, answer, 40 * 128 + 84)
        }
        for (i in 0 until payments) {
            select("08A1B2C3", if (i == 0) 0 else 20_000_000)
            command("E080", "0578809002")
            command("0200A404000E325041592E5359532E444446303100", "026F0A8408A0000000000000019000")
            command("0300A4040007A000000999000100", "036F148407A0000009990001A509500754455354504159" + "9000")
            command("0280AE8000021122" + "00", "0277049F2701809000")
            command("C2", "C2")
        }
        repeat(3) { select("11223344", 400_000) }
        select("55667788", 3_000_000)
        command("E080", "0578809002")
        command("0200B0000010", "026982")
        out
    }
}
