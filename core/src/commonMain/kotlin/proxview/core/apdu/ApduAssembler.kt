package proxview.core.apdu

import proxview.core.trace.CardType
import proxview.core.trace.CrcState
import proxview.core.trace.Frame
import proxview.core.trace.u8

/** An APDU out of the I-blocks, chained ones put together. */
class Apdu(
    val type: CardType,
    val response: Boolean,
    val data: ByteArray,
    val start: Long,
    val end: Long,
    /** Numbers of the first and the last frame it came in */
    val frames: IntRange,
    /** The first one after the card was activated */
    val activation: Boolean,
    /** The first byte of the command when that is no APDU (see Native), in its answer as well. -1 for an APDU */
    val native: Int = -1,
)

/** Feed it every frame in order, it returns an APDU when its last block came. */
class ApduAssembler {
    private class Open(val start: Long, val first: Int, val activation: Boolean) {
        var data = ByteArray(0)
    }

    /** Where the data of a block is in its APDU: at `offset` of `soFar`, which ends with it. */
    class Place(val soFar: ByteArray, val offset: Int, val last: Boolean, val native: Int = -1)

    /** Of the frame added last, null if it was no I-block with a right CRC */
    var place: Place? = null
        private set
    private val places = arrayOfNulls<Place>(2)

    private val open = arrayOfNulls<Open>(2)
    private val lastBlock = intArrayOf(-1, -1)
    private var activation = false
    private var native = -1
    private var before: Frame? = null           // the frame before this one, and the one before that
    private var before2: Frame? = null

    fun add(f: Frame): Apdu? {
        place = null
        val result = step(f)
        before2 = before
        before = f
        return result
    }

    private fun reset() {
        open.fill(null)
        lastBlock.fill(-1)
        native = -1
    }

    private fun step(f: Frame): Apdu? {
        when (f.name) {
            "S(DESELECT)" -> reset()
            "RATS", "ATTRIB" -> {
                reset()
                activation = true
            }
        }
        if (f.name != "I-block" || f.crc != CrcState.OK || f.type == CardType.F) return null
        val d = f.data
        val pcb = d.u8(0)
        // a byte for the CID, one for the NAD
        val header = 1 + (pcb ushr 3 and 1) + (pcb ushr 2 and 1)
        if (d.size < header + 2) return null
        val side = if (f.response) 1 else 0
        // the same block once more, after an error
        val b2 = before2
        if (lastBlock[side] == pcb and 1 && b2 != null && before?.response != f.response && b2.data.contentEquals(d)) {
            place = places[side]
            return null
        }
        if (before?.name == "I-block" && before?.response == f.response) open[side] = null
        lastBlock[side] = pcb and 1

        val a = open[side] ?: Open(f.start, f.number, activation).also {
            open[side] = it
            activation = false
        }
        val offset = a.data.size
        a.data += d.copyOfRange(header, d.size - 2)
        val last = pcb and 0x10 == 0
        if (!f.response) native = if (last && Native.isCommand(a.data)) a.data.u8(0) else -1
        place = Place(a.data, offset, last, native)
        places[side] = place
        if (pcb and 0x10 != 0) return null
        open[side] = null
        return Apdu(f.type, f.response, a.data, a.start, f.end, a.first..f.number, a.activation, native)
    }
}
