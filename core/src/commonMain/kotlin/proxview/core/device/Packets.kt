package proxview.core.device

import proxview.core.live.FieldChange
import proxview.core.trace.CardType
import proxview.core.trace.Crc
import proxview.core.trace.u16
import proxview.core.trace.u32
import proxview.core.trace.u8

/** Command numbers of the firmware, `pm3_cmd.h`. */
object Cmd {
    const val DEBUG_PRINT = 0x0100
    const val PING = 0x0109
    const val CAPABILITIES = 0x0112
    const val QUIT_SESSION = 0x0113
    const val BREAK_LOOP = 0x0118
    const val BATTERY = 0x0184
    const val HF_SNIFF_AB = 0x1424
    const val HF_SNIFF_AB_LIVE = 0x1425

    // the sniffers for one type, and the trace afterwards
    const val HF_SNIFF_B = 0x0382
    const val HF_SNIFF_A = 0x0383
    const val HF_SNIFF_FELICA = 0x03A1
    const val DOWNLOAD = 0x0207
    const val DOWNLOADED = 0x0208

    const val SNIFF_FELICA = 0x01
    const val SNIFF_LIVE = 0x02

    const val SUCCESS = 0
    const val NOT_IMPLEMENTED = -6
}

class Packet(val command: Int, val status: Int, val data: ByteArray)

object Packets {
    /** `PM3a`, length with the flag of the new frames, command, data, CRC. */
    fun command(cmd: Int, data: ByteArray = ByteArray(0)): ByteArray {
        val p = ByteArray(8 + data.size + 2)
        "PM3a".encodeToByteArray().copyInto(p)
        p[4] = data.size.toByte()
        p[5] = (data.size shr 8 or 0x80).toByte()
        p[6] = cmd.toByte()
        p[7] = (cmd shr 8).toByte()
        data.copyInto(p, 8)
        val crc = Crc.A.of(p, 0, p.size - 2)
        p[p.size - 2] = crc.toByte()
        p[p.size - 1] = (crc shr 8).toByte()
        return p
    }
}

/** Finds the packets in what comes from the device, in pieces of any size, and goes on after damaged ones. */
class PacketReader {
    private var rest = ByteArray(0)

    /** Bytes that belonged to no packet. */
    var skipped = 0
        private set

    fun feed(bytes: ByteArray): List<Packet> {
        val d = if (rest.isEmpty()) bytes else rest + bytes
        val out = ArrayList<Packet>()
        var p = 0
        while (true) {
            while (p < d.size && !magic(d, p)) {
                p++
                skipped++
            }
            if (d.size - p < HEAD) break
            val n = d.u16(p + 4) and 0x7FFF
            if (n > MAX) {
                p++
                skipped++
                continue
            }
            val end = p + HEAD + n + 2
            if (end > d.size) break
            val sum = d.u16(end - 2)
            if (sum != PLACEHOLDER && sum != Crc.A.of(d, p, end - 2)) {
                p++
                skipped++
                continue
            }
            out += Packet(d.u16(p + 8), d[p + 6].toInt(), d.copyOfRange(p + HEAD, end - 2))
            p = end
        }
        rest = d.copyOfRange(p, d.size)
        return out
    }

    // the start of it, at the end of what is there
    private fun magic(d: ByteArray, at: Int): Boolean {
        for (i in 0 until minOf(4, d.size - at)) if (d[at + i] != MAGIC[i]) return false
        return true
    }

    private companion object {
        val MAGIC = "PM3b".encodeToByteArray()
        const val HEAD = 10
        const val MAX = 4096 + 64
        const val PLACEHOLDER = 0x3362
    }
}

/** What the firmware says it can do, `capabilities_t`. */
class Capabilities(d: ByteArray) {
    val version = if (d.isNotEmpty()) d.u8(0) else 0

    /** From version 6 on the bits of HF are where they are read here, firmware before has fewer fields in front of them */
    private val known = version >= KNOWN

    /** In the struct from version 8 on. Before, the bit is something else, or not there */
    val isPm5 = version >= PM5 && bit(d, 12, 4)
    val hfSniff = !known || bit(d, 10, 4)

    /** What a sniffer for one type is there for. Older firmware: all of them, it answers for the one it does not have */
    val types = if (!known) CardType.entries.toList() else listOfNotNull(CardType.A.takeIf { bit(d, 10, 6) }, CardType.B.takeIf { bit(d, 10, 7) }, CardType.F.takeIf { bit(d, 11, 1) })

    private fun bit(d: ByteArray, i: Int, n: Int) = i < d.size && d.u8(i) ushr n and 1 != 0

    private companion object {
        const val KNOWN = 6
        const val PM5 = 8
    }
}

/** Head of a live packet, `sniff_live_t`. */
class LivePacket private constructor(
    val sequence: Long,
    /** Frames that the device had no room for, so far */
    val lost: Long,
    /** Times a card could answer, and the signal was at the limit of the ADC, so far */
    val waits: Long,
    val pinned: Long,
    /** Level of the type A and type B card in ADC steps, 0 is no answer */
    val levelA: Int,
    val levelB: Int,
    val records: ByteArray,
    /** Times still with the 32 bits of the device */
    val field: List<FieldChange>,
) {
    companion object {
        private const val HEAD = 20

        fun of(p: Packet): LivePacket? {
            val d = p.data
            if (d.size < HEAD) return null
            val n = d.u16(18)
            if (HEAD + n > d.size) return null
            return LivePacket(d.u32(0), d.u32(4), d.u32(8), d.u32(12), d.u8(16), d.u8(17), d.copyOfRange(HEAD, HEAD + n), FieldChange.of(d.copyOfRange(HEAD + n, d.size)))
        }
    }
}
