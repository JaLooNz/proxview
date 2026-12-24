package proxview.core.log

import proxview.core.live.FieldChange

/**
 * A capture with everything around it: a note, where one was in it, the log. The file is lines of `key=value`, an
 * empty line, then the trace as it is. Readers skip keys that they do not know.
 */
class Session(
    val trace: ByteArray,
    /** Name of the capture it was made from */
    val capture: String = "",
    val note: String = "",
    val tab: String = "",
    /** The window of the timeline, in carrier periods */
    val span: Pair<Double, Double>? = null,
    /** Number of the selected frame, position of the selected APDU */
    val frame: Int? = null,
    val apdu: Int? = null,
    val lostFrames: Long = 0,
    val lostPackets: Long = 0,
    val log: List<Line> = emptyList(),
    /** Changes of the reader's field, the trace has no place for them */
    val field: List<FieldChange> = emptyList(),
) {
    class Line(val stamp: String, val text: String, val warning: Boolean)

    fun write(): ByteArray {
        val head = buildString {
            append(MAGIC).append('\n')
            fun put(key: String, value: Any?) {
                if (value != null && value != "") append(key).append('=').append(escape(value.toString())).append('\n')
            }
            put("capture", capture)
            put("note", note)
            put("tab", tab)
            put("span", span?.let { "${it.first} ${it.second}" })
            put("frame", frame)
            put("apdu", apdu)
            put("lost-frames", lostFrames)
            put("lost-packets", lostPackets)
            put("field", field.joinToString(" ") { "${it.at}:${if (it.on) 1 else 0}:${it.millivolts}" })
            for (l in log) put(if (l.warning) "warning" else "log", "${l.stamp} ${l.text}")
            append("trace-bytes=").append(trace.size).append("\n\n")
        }
        return head.encodeToByteArray() + trace
    }

    companion object {
        const val EXTENSION = "pvsession"
        private const val MAGIC = "ProxView session 1"

        fun isSession(data: ByteArray): Boolean {
            val m = "ProxView session ".encodeToByteArray()
            return data.size > m.size && m.indices.all { data[it] == m[it] }
        }

        /** Null if it is none, or if a part of it is missing. */
        fun read(data: ByteArray): Session? {
            if (!isSession(data)) return null
            val lines = ArrayList<String>()
            var p = 0
            while (true) {
                var e = p
                while (e < data.size && data[e] != '\n'.code.toByte()) e++
                if (e >= data.size) return null
                val line = data.decodeToString(p, e)
                p = e + 1
                if (line.isEmpty()) break
                lines += line
            }
            if (lines[0] != MAGIC) return null
            val log = ArrayList<Line>()
            val map = HashMap<String, String>()
            for (l in lines.drop(1)) {
                val key = l.substringBefore('=')
                val value = unescape(l.substringAfter('=', ""))
                if (key == "log" || key == "warning") {
                    log += Line(value.substringBefore(' '), value.substringAfter(' ', ""), key == "warning")
                } else {
                    map[key] = value
                }
            }
            val n = map["trace-bytes"]?.toIntOrNull() ?: return null
            if (n < 0 || data.size - p < n) return null
            val span = map["span"]?.split(' ')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 && it[0].isFinite() && it[1].isFinite() && it[0] < it[1] }
            return Session(
                data.copyOfRange(p, p + n), map["capture"] ?: "", map["note"] ?: "", map["tab"] ?: "", span?.let { it[0] to it[1] },
                map["frame"]?.toIntOrNull(), map["apdu"]?.toIntOrNull(),
                map["lost-frames"]?.toLongOrNull() ?: 0, map["lost-packets"]?.toLongOrNull() ?: 0, log,
                map["field"]?.split(' ')?.mapNotNull(::change) ?: emptyList(),
            )
        }

        private fun change(s: String): FieldChange? {
            val p = s.split(':').mapNotNull { it.toLongOrNull() }
            return if (p.size == 3) FieldChange(p[0], p[1] != 0L, p[2].toInt()) else null
        }

        private fun escape(s: String) = s.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n")

        private fun unescape(s: String) = buildString {
            var i = 0
            while (i < s.length) {
                if (s[i] == '\\' && i + 1 < s.length) {
                    append(if (s[i + 1] == 'n') '\n' else s[i + 1])
                    i += 2
                } else {
                    append(s[i++])
                }
            }
        }
    }
}
