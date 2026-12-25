package proxview.core.live

import proxview.core.apdu.Apdu
import proxview.core.apdu.ApduAssembler
import proxview.core.apdu.ApduDecoder
import proxview.core.apdu.ApduText
import proxview.core.timing.FieldRules
import proxview.core.timing.TimingRules
import proxview.core.timing.TimingWindow
import proxview.core.trace.ApduSegments
import proxview.core.trace.CardType
import proxview.core.trace.CrcState
import proxview.core.trace.Frame
import proxview.core.trace.FrameDecoder
import proxview.core.trace.FrameReader
import proxview.core.trace.FrameSegments
import proxview.core.trace.FrameText
import proxview.core.trace.Modulation
import proxview.core.trace.ModulationRules
import proxview.core.trace.Phase
import proxview.core.trace.PhaseRules
import proxview.core.trace.Segment
import proxview.core.trace.TraceParser
import proxview.core.trace.isPoll

/** A line of the live view. */
sealed interface Row {
    val key: Int

    class FrameRow(
        override val key: Int,
        val frame: Frame,
        val limits: List<TimingWindow>,
        val segments: List<Segment>,
        val text: FrameText,
        val modulation: Modulation,
        val phase: Phase?,
        /** Carrier periods since the end of the frame before, null for the first one */
        val gap: Long?,
    ) : Row {
        val late get() = limits.any { !it.met }
    }

    /** Polling commands without an answer, counted instead of listed. `from` is the first of them */
    data class PollRow(override val key: Int, val count: Int, val from: Long, val to: Long, val types: Set<CardType>, val fieldOffs: Int = 0, val fieldBad: Int = 0) : Row

    /** The field of the reader came or went. `after`: how long it was the other way, null if that is not known */
    class FieldRow(override val key: Int, val change: FieldChange, val after: Long?, val limits: List<TimingWindow>) : Row

    class NoteRow(override val key: Int, val text: String, val warning: Boolean) : Row
}

/** `gap`: carrier periods since the end of the APDU before */
class ApduRow(val key: Int, val apdu: Apdu, val text: ApduText, val segments: List<Segment>, val gap: Long?)

/**
 * All that is known of a capture, live or from a file: frames, APDUs, timing. The lists can be observable ones of the
 * user interface. Not thread safe, call it from one place. `limit`: rows to keep, the file has all of them.
 */
class CaptureModel(
    val rows: MutableList<Row> = ArrayList(),
    val apdus: MutableList<ApduRow> = ArrayList(),
    private val limit: Int = 50_000,
    showCardNumbers: Boolean = false,
    /** False if the times of the capture are too rough for limits */
    private val exact: Boolean = true,
    /** The cards, one after the other */
    val visits: MutableList<Visit> = ArrayList(),
) {
    /** For the timeline, in the order of their start. Every frame has one, those that are only counted as well */
    val frameBars = ArrayList<Bar>()
    val apduBars = ArrayList<Bar>()

    /** Where one side goes on at another bit rate */
    class RateChange(val at: Long, val modulation: Modulation)

    val rateChanges = ArrayList<RateChange>()

    /** All changes of the reader's field, in the order of their time. Empty if the firmware does not watch it */
    val field = ArrayList<FieldChange>()

    /** The field was on or off, `limits` of the time that it was off */
    class FieldTime(val from: Long, val to: Long, val on: Boolean, val limits: List<TimingWindow>)

    /** Those that are over */
    val fieldTimes = ArrayList<FieldTime>()

    /** Where a card was activated, and where the protocol of part 4 ran */
    class PhaseTime(val phase: Phase, val from: Long, val to: Long)

    val phases = ArrayList<PhaseTime>()
    private var phaseEnds = true
    private val phaseRules = PhaseRules()
    private val fieldRules = FieldRules()
    private var turnedAt: Long? = null
    private var turned: FieldChange? = null        // the last one that came or went

    private val parser = TraceParser()
    private val decoder = FrameDecoder()
    private val assembler = ApduAssembler()
    private val text = ApduDecoder(showCardNumbers)
    private val timing = TimingRules()
    private val reader = FrameReader()
    private val modulations = ModulationRules(exact)
    private val visitRules = VisitRules(visits)
    private var nextKey = 0

    private class Ready(val frame: Frame, val limits: List<TimingWindow>, val segments: List<Segment>, val text: FrameText, val modulation: Modulation, val phase: Phase?, val gap: Long?)

    private var held: Ready? = null
    private var lastEnd: Long? = null
    private var lastApduEnd: Long? = null
    private var polls: Row.PollRow? = null
    private var pollsAt = -1

    var frames = 0
        private set
    /** Those with a name or a right checksum */
    var known = 0
        private set
    var crcErrors = 0
        private set
    var limitsBroken = 0
        private set
    var start = 0L
        private set
    var end = 0L
        private set

    /** A recording of something else: hardly any frame makes sense. The device records other kinds of cards in the same format */
    val foreign get() = frames >= 5 && known * 10 < frames

    /** Trace records of the device or a file. Returns the frames in them */
    fun add(records: ByteArray): List<Frame> {
        val out = parser.parse(records).map(decoder::decode)
        for (f in out) add(f)
        if (rows.size > limit) trim()
        // a reader without a card fills one line only, but many bars
        if (frameBars.size > 2 * limit) forget(frameBars[limit / 2].start)
        return out
    }

    private val waiting = ArrayList<FieldChange>()

    /** Those of a session, before its trace. Each goes in when its time comes */
    fun loadField(changes: List<FieldChange>) {
        waiting += changes
    }

    private fun fieldUntil(at: Long) {
        val n = waiting.indexOfFirst { it.at > at }.let { if (it < 0) waiting.size else it }
        if (n == 0) return
        val now = waiting.subList(0, n)
        addField(now.toList(), raw = false)
        now.clear()
    }

    private fun add(f: Frame) {
        fieldUntil(f.start)
        if (frames++ == 0) start = minOf(f.start, field.firstOrNull()?.at ?: f.start)
        end = maxOf(end, f.end)
        if (f.crc == CrcState.BAD) crcErrors++
        if (f.name.isNotEmpty() || f.crc == CrcState.OK) known++
        val limits = if (exact) timing.next(f) + fieldRules.next(f) else emptyList()
        if (limits.any { !it.met }) limitsBroken++
        val apdu = assembler.add(f)
        val apduText = apdu?.let(text::decode)
        var apduRow: ApduRow? = null
        if (apdu != null && apduText != null) {
            val row = ApduRow(nextKey++, apdu, apduText, ApduSegments.of(apdu.data, apdu.response, true, apdu.native >= 0), lastApduEnd?.let { apdu.start - it })
            lastApduEnd = apdu.end
            apduRow = row
            apdus += row
            apduBars += Timeline.apduBar(row)
        }

        val ready = Ready(f, limits, FrameSegments.of(f, assembler.place), reader.read(f, assembler.place, apdu, apduText), modulations.next(f), phaseRules.next(f), lastEnd?.let { f.start - it })
        lastEnd = f.end
        val change = ready.modulation.change != null
        if (change) rateChanges += RateChange(f.start, ready.modulation)
        // one with another bit rate is listed, not only counted
        if (!change && f.isPoll(held != null || polls != null)) {
            countHeld()
            held = ready
            return
        }
        if (!f.response) countHeld()
        polls = null
        held?.let(::put)
        held = null
        put(ready)
        // after its frame, that can begin the visit
        apduRow?.let(visitRules::apdu)
    }

    private fun put(r: Ready) {
        val row = Row.FrameRow(nextKey++, r.frame, r.limits, r.segments, r.text, r.modulation, r.phase, r.gap)
        rows += row
        phase(r.phase, r.frame)
        frameBars += Timeline.frameBar(row)
        visitRules.frame(r.frame, row.late)
    }

    private fun phase(p: Phase?, f: Frame) {
        val last = phases.lastOrNull()
        val begins = !f.response && f.name in PhaseRules.POLLS
        if (p != null && last != null && last.phase == p && !phaseEnds && !begins) {
            phases[phases.lastIndex] = PhaseTime(p, last.from, f.end)
        } else if (p != null) {
            // the pause between the two belongs to the one before
            if (last != null && !phaseEnds && !begins) phases[phases.lastIndex] = PhaseTime(last.phase, last.from, f.start)
            phases += PhaseTime(p, f.start, f.end)
        }
        phaseEnds = p == null
    }

    private fun countHeld() {
        val f = held?.frame ?: return
        val limits = held?.limits.orEmpty()
        held = null
        val p = polls
        if (p == null || pollsAt >= rows.size || rows[pollsAt] !== p) {
            pollsAt = rows.size
            rows += Row.PollRow(nextKey++, 1, f.start, f.end, setOf(f.type)).also { polls = it }
        } else {
            rows[pollsAt] = p.copy(count = p.count + 1, to = f.end, types = p.types + f.type).also { polls = it }
        }
        frameBars += Bar(polls!!.key, f.type, f.start, f.end, false, f.name, limits.any { !it.met }, limits)
    }

    /**
     * Changes of the field, from the device or a session. `raw`: with the 32 bit time of the device. What a reader does
     * between polling commands without an answer is counted with them. Returns them with the time of the capture
     */
    fun addField(changes: List<FieldChange>, raw: Boolean = true): List<FieldChange> {
        val out = ArrayList<FieldChange>()
        for (c in changes) {
            val at = if (raw) unwrap(c.at) else c.at
            val change = c.copy(at = at)
            end = maxOf(end, at)
            field += change
            out += change
            if (frames == 0 && field.size == 1) start = at
            val before = turned
            // a step: for the timeline
            if (before?.on == change.on) continue
            turned = change
            // how it was at the beginning may have been so for long: no change, and its length is not known
            val since = turnedAt
            turnedAt = if (before == null) null else at
            val after = since?.let { at - it }
            val times = if (before == null) emptyList() else fieldRules.turn(change.on, at)
            val bad = times.any { !it.met }
            if (bad) limitsBroken++
            if (since != null) fieldTimes += FieldTime(since, at, !change.on, times)
            if (!change.on) {
                phaseRules.fieldOff()
                visitRules.fieldOff()
                phaseEnds = true
            }
            val p = polls
            if (p != null && pollsAt < rows.size && rows[pollsAt] === p) {
                rows[pollsAt] = p.copy(fieldOffs = p.fieldOffs + if (change.on) 0 else 1, fieldBad = p.fieldBad + if (bad) 1 else 0).also { polls = it }
            } else if (held == null || !change.on) {
                // it went after a command without an answer: that one is over
                val alone = held != null
                countHeld()
                if (alone) {
                    rows[pollsAt] = polls!!.copy(fieldOffs = 1).also { polls = it }
                } else {
                    rows += Row.FieldRow(nextKey++, change, after, times)
                }
            }
        }
        if (field.size > limit) field.subList(0, limit / 10).clear()
        return out
    }

    /** The time of the device starts over after 316 s: the one closest to the last frame or change. */
    private fun unwrap(at: Long): Long {
        val near = maxOf(lastEnd ?: 0, field.lastOrNull()?.at ?: 0)
        var t = at + near / WRAP * WRAP
        if (t < near - WRAP / 2) t += WRAP
        if (t > near + WRAP / 2 && t >= WRAP) t -= WRAP
        return t
    }

    fun note(text: String, warning: Boolean = false) {
        polls = null
        rows += Row.NoteRow(nextKey++, text, warning)
    }

    /** At the end of a capture: a polling command that still waits for its answer is counted. */
    fun finish() {
        fieldUntil(Long.MAX_VALUE)
        countHeld()
    }

    private fun trim() {
        val n = limit / 10
        rows.subList(0, n).clear()
        pollsAt -= n
        if (pollsAt < 0) polls = null
        val first = (rows.firstOrNull { it is Row.FrameRow } as? Row.FrameRow)?.frame?.start ?: return
        val old = apdus.indexOfFirst { it.apdu.start >= first }
        if (old > 0) apdus.subList(0, old).clear()
        forget(first)
    }

    /** What the timeline has from before `first`. */
    private fun forget(first: Long) {
        start = first
        frameBars.subList(0, frameBars.indexOfFirst { it.start >= first }.coerceAtLeast(0)).clear()
        rateChanges.removeAll { it.at < first }
        // one before it: how it was then
        val gone = field.indexOfFirst { it.at >= first }
        if (gone > 1) field.subList(0, gone - 1).clear()
        fieldTimes.removeAll { it.to < first }
        visits.removeAll { it.end < first }
        phases.removeAll { it.to < first }
        apduBars.subList(0, apduBars.indexOfFirst { it.start >= first }.coerceAtLeast(0)).clear()
    }

    private companion object {
        const val WRAP = 0x100000000L
    }
}
