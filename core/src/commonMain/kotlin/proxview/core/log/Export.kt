package proxview.core.log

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
    SESSION(Session.EXTENSION, "application/octet-stream", "ProxView session, with note, log and RF field"),
    JSON("jsonl", "application/x-ndjson", "A JSON object for each frame"),
}

/** Makes the other formats out of a trace. */
object Export {
    fun convert(trace: ByteArray, format: ExportFormat, stamp: String = ""): ByteArray = when (format) {
        ExportFormat.TRACE, ExportFormat.SESSION -> trace
        ExportFormat.CSV -> csv(trace, stamp).encodeToByteArray()
        ExportFormat.TEXT -> text(trace, stamp).encodeToByteArray()
        ExportFormat.JSON -> json(trace).encodeToByteArray()
    }

    fun frames(trace: ByteArray): List<Frame> {
        val decoder = FrameDecoder()
        return TraceParser().parse(trace).map(decoder::decode)
    }

    /** The table of `trace export` of the desktop client. */
    private fun csv(trace: ByteArray, stamp: String) = buildString {
        append("\uFEFF# Trace ProxView $stamp\n")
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

    private fun text(trace: ByteArray, stamp: String) = buildString {
        append("ProxView $stamp\n\n     start us      us  dir type  crc  frame\n")
        val assembler = ApduAssembler()
        val decoder = ApduDecoder()
        val timing = TimingRules()
        val reader = FrameReader()
        val modulations = ModulationRules()
        for (f in frames(trace)) {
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
            for (w in timing.next(f)) if (!w.met) append(" ".repeat(35)).append("! ").append(w.text()).append('\n')
            if (a != null && t != null) {
                append(" ".repeat(35)).append(if (a.response) "< " else "> ").append(t.title).append('\n')
                for (l in t.details) append(" ".repeat(37)).append(l).append('\n')
            }
        }
    }

    private fun json(trace: ByteArray) = buildString {
        for (f in frames(trace)) append(jsonLine(f)).append('\n')
    }

    /** One line for other programs. */
    fun jsonLine(f: Frame): String =
        "{\"n\":${f.number},\"start_us\":${f.startUs},\"end_us\":${f.endUs},\"from\":\"${if (f.response) "card" else "reader"}\"," +
            "\"type\":\"${f.type.letter}\",\"name\":\"${f.name}\",\"crc\":\"${f.crc.name.lowercase()}\",\"data\":\"${f.data.hex("")}\"}"
}
