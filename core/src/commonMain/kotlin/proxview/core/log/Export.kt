package proxview.core.log

import proxview.core.live.CaptureModel
import proxview.core.live.Row
import proxview.core.replay.Replay
import proxview.core.live.FieldChange
import proxview.core.live.Timeline
import proxview.core.live.Visit
import proxview.core.apdu.ApduAssembler
import proxview.core.apdu.ApduDecoder
import proxview.core.timing.TimingRules
import proxview.core.trace.Frame
import proxview.core.trace.FrameDecoder
import proxview.core.trace.FrameReader
import proxview.core.trace.ModulationRules
import proxview.core.trace.TraceParser
import proxview.core.trace.hex

enum class ExportFormat(val extension: String, val mime: String, val label: String) {
    /** What the desktop client reads with `trace load` */
    TRACE("trace", "application/octet-stream", "Proxmark trace"),
    CSV("csv", "text/csv", "Frame list, CSV"),
    TEXT("txt", "text/plain", "Frames and APDUs, text"),
    /** Only of a file that is one, see [Session] */
    REPLAY("replay", "application/octet-stream", "Replay script, the APDU exchanges with their gaps, to feed a simulated card"),
    SESSION(Session.EXTENSION, "application/octet-stream", "ProxView session, with note, log and RF field"),
    JSON("jsonl", "application/x-ndjson", "A JSON object for each frame"),
}

/** Makes the other formats out of a trace. */
object Export {
    /** `field`: changes of the reader's field, `exact`: false if the times are too rough for limits. Both are for the text */
    fun convert(trace: ByteArray, format: ExportFormat, stamp: String = "", field: List<FieldChange> = emptyList(), exact: Boolean = true): ByteArray = when (format) {
        ExportFormat.REPLAY -> replay(trace)
        ExportFormat.TRACE, ExportFormat.SESSION -> trace
        ExportFormat.CSV -> csv(trace, stamp).encodeToByteArray()
        ExportFormat.TEXT -> text(trace, stamp, field, exact).encodeToByteArray()
        ExportFormat.JSON -> json(trace).encodeToByteArray()
    }

    private fun replay(trace: ByteArray): ByteArray {
        val model = CaptureModel(limit = Int.MAX_VALUE / 4)
        model.add(trace)
        model.finish()
        val frames = model.rows.filterIsInstance<Row.FrameRow>().map { it.frame }
        return Replay.encode(Replay.scriptOf(frames, model.apdus.map { it.apdu }))
    }

    fun frames(trace: ByteArray): List<Frame> {
        val decoder = FrameDecoder()
        return TraceParser().parse(trace).map(decoder::decode)
    }

    /** The version of the table, that of `trace export` of the desktop client: test tools read the first line */
    private const val CSV_VERSION = "1.0.0"
    private val CAPTURE_TIME = Regex("(\\d{4})(\\d{2})(\\d{2})-(\\d{2})(\\d{2})(\\d{2})")

    /** The time in a capture's name, `hf-20261231-185617`, the way the desktop client writes it: `2026-12-31-18-56-17` */
    internal fun csvStamp(stamp: String) =
        CAPTURE_TIME.find(stamp)?.destructured?.let { (y, mo, d, h, mi, s) -> "$y-$mo-$d-$h-$mi-$s" } ?: stamp

    /** The table of `trace export` of the desktop client. */
    private fun csv(trace: ByteArray, stamp: String) = buildString {
        append("\uFEFF# Trace ProxView Version: $CSV_VERSION ${csvStamp(stamp)}\n")
        append("number;direction (P,L,none);frame name;frame bytes;modulation type (A,B,F,V,none);starting time (\u00B5s);end time (\u00B5s)\n")
        for (f in frames(trace)) {
            append(f.number).append(';').append(if (f.response) 'L' else 'P').append(';').append(f.name).append(';')
            append(f.data.hex("")).append(';').append(f.type.letter).append(';').append(us(f.start)).append(';').append(us(f.end)).append('\n')
        }
    }

    // 1,234,567.8
    internal fun us(periods: Long): String {
        val t = Frame.tenths(periods)
        val s = (t / 10).toString()
        return buildString {
            for (i in s.indices) {
                if (i > 0 && (s.length - i) % 3 == 0) append(',')
                append(s[i])
            }
            append('.').append(t % 10)
        }
    }

    private fun text(trace: ByteArray, stamp: String, field: List<FieldChange>, exact: Boolean) = buildString {
        append("ProxView $stamp\n\n")
        val model = CaptureModel(limit = Int.MAX_VALUE / 4, exact = exact)
        model.loadField(field)
        model.add(trace)
        model.finish()
        for (v in model.visits) append(card(v)).append('\n')
        if (model.visits.isNotEmpty()) append('\n')
        val times = model.fieldTimes.toMutableList()
        append("     start us      us  dir type  crc  frame\n")
        val assembler = ApduAssembler()
        val decoder = ApduDecoder()
        val timing = TimingRules()
        val reader = FrameReader()
        val modulations = ModulationRules(exact)
        fun fieldUntil(at: Long) {
            while (times.isNotEmpty() && times[0].to <= at) {
                val t = times.removeAt(0)
                append(us(t.to).padStart(13)).append(if (t.on) "          RF field off, was on " else "          RF field on, was off ").append(Timeline.length((t.to - t.from).toDouble())).append('\n')
                for (w in t.limits) if (!w.met) append(" ".repeat(35)).append("! ").append(w.text()).append('\n')
            }
        }
        for (f in frames(trace)) {
            fieldUntil(f.start)
            val a = assembler.add(f)
            val t = a?.let(decoder::decode)
            val r = reader.read(f, assembler.place, a, t)
            append(us(f.start).padStart(13)).append((Frame.tenths(f.end - f.start) / 10).toString().padStart(8))
            append(if (f.response) "  Tag  " else "  Rdr  ").append(f.type.letter).append("    ").append(f.crc.name.lowercase().padEnd(5))
            append(f.data.hex())
            if (r.title.isNotEmpty()) append("   ").append(r.title)
            append('\n')
            modulations.next(f).longChange?.let { append(" ".repeat(35)).append(it).append('\n') }
            if (f.name != "I-block") for (l in r.details) append(" ".repeat(35)).append(l).append('\n')
            if (exact) for (w in timing.next(f)) if (!w.met) append(" ".repeat(35)).append("! ").append(w.text()).append('\n')
            if (a != null && t != null) {
                append(" ".repeat(35)).append(if (a.response) "< " else "> ").append(t.title).append('\n')
                for (l in t.details) append(" ".repeat(37)).append(l).append('\n')
            }
        }
        fieldUntil(Long.MAX_VALUE)
    }

    private fun card(v: Visit) = buildString {
        append("Card ").append(v.type.letter).append(' ').append(v.id.ifEmpty { "without a number" }).append(" at ").append(us(v.start)).append(" us, took ")
        append(Timeline.length((v.end - v.start).toDouble())).append(", ${v.frames} frames, ${v.apdus} commands")
        for (a in v.applications) append(", ").append(a.aid).append(if (a.label.isEmpty()) "" else " \"${a.label}\"")
        if (v.decision.isNotEmpty()) append(", ").append(v.decision)
        if (v.refused > 0) append(", ${v.refused} refused")
        if (v.crcErrors > 0) append(", ${v.crcErrors} CRC errors")
        if (v.outsideLimits > 0) append(", ${v.outsideLimits} outside limits")
    }

    private fun json(trace: ByteArray) = buildString {
        for (f in frames(trace)) append(jsonLine(f)).append('\n')
    }

    /** One line for other programs. */
    fun jsonLine(f: Frame): String =
        "{\"n\":${f.number},\"start_us\":${f.startUs},\"end_us\":${f.endUs},\"from\":\"${if (f.response) "card" else "reader"}\"," +
            "\"type\":\"${f.type.letter}\",\"name\":\"${f.name}\",\"crc\":\"${f.crc.name.lowercase()}\",\"data\":\"${f.data.hex("")}\"}"
}
