package proxview.core.live

import proxview.core.apdu.Apdu
import proxview.core.apdu.ApduAssembler
import proxview.core.apdu.ApduDecoder
import proxview.core.apdu.ApduText
import proxview.core.timing.TimingRules
import proxview.core.timing.TimingWindow
import proxview.core.trace.CardType
import proxview.core.trace.CrcState
import proxview.core.trace.Frame
import proxview.core.trace.FrameDecoder
import proxview.core.trace.TraceParser
import proxview.core.trace.u8

/** A line of the live view. */
sealed interface Row {
    val key: Int

    class FrameRow(override val key: Int, val frame: Frame, val limits: List<TimingWindow>) : Row {
        val late get() = limits.any { !it.met }
    }

    /** Polling commands without an answer, counted instead of listed. `from` is the first of them */
    data class PollRow(override val key: Int, val count: Int, val from: Long, val to: Long) : Row

    class NoteRow(override val key: Int, val text: String, val warning: Boolean) : Row
}

class ApduRow(val key: Int, val apdu: Apdu, val text: ApduText)

/**
 * All that is known of a capture, live or from a file: frames, APDUs, timing. The lists can be observable ones of the
 * user interface. Not thread safe, call it from one place. `limit`: rows to keep, the file has all of them.
 */
class CaptureModel(
    val rows: MutableList<Row> = ArrayList(),
    val apdus: MutableList<ApduRow> = ArrayList(),
    private val limit: Int = 50_000,
    showCardNumbers: Boolean = false,
) {
    /** For the timeline, in the order of their start. Every frame has one, those that are only counted as well */
    val frameBars = ArrayList<Bar>()
    val apduBars = ArrayList<Bar>()

    private val parser = TraceParser()
    private val decoder = FrameDecoder()
    private val assembler = ApduAssembler()
    private val text = ApduDecoder(showCardNumbers)
    private val timing = TimingRules()
    private var nextKey = 0
    private var held: Pair<Frame, List<TimingWindow>>? = null
    private var polls: Row.PollRow? = null
    private var pollsAt = -1

    var frames = 0
        private set
    var crcErrors = 0
        private set
    var limitsBroken = 0
        private set
    var start = 0L
        private set
    var end = 0L
        private set

    /** Trace records of the device or a file. Returns the frames in them */
    fun add(records: ByteArray): List<Frame> {
        val out = parser.parse(records).map(decoder::decode)
        for (f in out) add(f)
        if (rows.size > limit) trim()
        return out
    }

    private fun add(f: Frame) {
        if (frames++ == 0) start = f.start
        end = maxOf(end, f.end)
        if (f.crc == CrcState.BAD) crcErrors++
        val limits = timing.next(f)
        if (limits.any { !it.met }) limitsBroken++
        assembler.add(f)?.let { a ->
            val row = ApduRow(nextKey++, a, text.decode(a))
            apdus += row
            apduBars += Timeline.apduBar(row)
        }

        if (isPoll(f, held != null || polls != null)) {
            countHeld()
            held = f to limits
            return
        }
        if (!f.response) countHeld()
        polls = null
        held?.let { (p, l) -> put(p, l) }
        held = null
        put(f, limits)
    }

    private fun put(f: Frame, limits: List<TimingWindow>) {
        val row = Row.FrameRow(nextKey++, f, limits)
        rows += row
        frameBars += Timeline.frameBar(row)
    }

    private fun countHeld() {
        val (f, limits) = held ?: return
        held = null
        val p = polls
        if (p == null || pollsAt >= rows.size || rows[pollsAt] !== p) {
            pollsAt = rows.size
            rows += Row.PollRow(nextKey++, 1, f.start, f.end).also { polls = it }
        } else {
            rows[pollsAt] = p.copy(count = p.count + 1, to = f.end).also { polls = it }
        }
        frameBars += Bar(polls!!.key, f.start, f.end, false, f.name, limits.any { !it.met }, limits)
    }

    fun note(text: String, warning: Boolean = false) {
        polls = null
        rows += Row.NoteRow(nextKey++, text, warning)
    }

    /** At the end of a capture: a polling command that still waits for its answer is counted. */
    fun finish() = countHeld()

    private fun trim() {
        val n = limit / 10
        rows.subList(0, n).clear()
        pollsAt -= n
        if (pollsAt < 0) polls = null
        val first = (rows.firstOrNull { it is Row.FrameRow } as? Row.FrameRow)?.frame?.start ?: return
        start = first
        val old = apdus.indexOfFirst { it.apdu.start >= first }
        if (old > 0) apdus.subList(0, old).clear()
        frameBars.subList(0, frameBars.indexOfFirst { it.start >= first }.coerceAtLeast(0)).clear()
        apduBars.subList(0, apduBars.indexOfFirst { it.start >= first }.coerceAtLeast(0)).clear()
    }

    private companion object {
        /** What a reader sends over and over while there is no card. HLTA is the end of a session too: only after others */
        fun isPoll(f: Frame, afterPoll: Boolean) = !f.response && when (f.type) {
            CardType.F -> f.data.u8(3) == 0
            else -> f.name in setOf("REQA", "WUPA", "REQB", "WUPB", "VASUP-A", "VASUP-B") || (afterPoll && f.name == "HLTA") ||
                (f.data.size == 5 && f.data.u8(0) == FrameDecoder.REQB)          // with a wrong CRC as well
        }
    }
}
