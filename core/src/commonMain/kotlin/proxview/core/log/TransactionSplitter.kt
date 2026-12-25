package proxview.core.log

import proxview.core.trace.Frame
import proxview.core.trace.FrameDecoder
import proxview.core.trace.TraceParser
import proxview.core.trace.isPoll

/**
 * Cuts a capture into transactions, live or from a file. One begins with the command that a card answers first. It ends when
 * nothing was sent for `pauseMs`, or when the card is gone: the reader sent the same polling command three times and got no
 * answer to anything. What a reader polls in between is in none of them. The times stay those of the whole capture.
 */
class TransactionSplitter(pauseMs: Int) {
    sealed interface Event {
        class Begin(val number: Int, val start: Long) : Event

        /** Trace records */
        class Data(val records: ByteArray) : Event

        class End(val number: Int, val start: Long, val end: Long, val frames: Int) : Event
    }

    private val pause = pauseMs * 13560L
    private val parser = TraceParser()
    private val decoder = FrameDecoder()
    private val held = ArrayList<Pair<Frame, ByteArray>>()
    private val unanswered = HashMap<List<Byte>, Int>()
    private var open = false
    private var begin = 0L
    private var last = 0L
    private var frames = 0
    var number = 0
        private set

    fun add(records: ByteArray): List<Event> {
        val out = ArrayList<Event>()
        var data = ByteArray(0)

        fun flush() {
            if (data.isNotEmpty()) out += Event.Data(data)
            data = ByteArray(0)
        }

        fun put(f: Frame, bytes: ByteArray) {
            data += bytes
            frames++
            last = f.end
        }

        for (r in parser.parse(records)) {
            val f = decoder.decode(r)
            val bytes = r.write()
            if (open && f.start - last > pause) {
                flush()
                out += close()
            }
            if (f.response) {
                if (!open) {
                    open = true
                    frames = 0
                    // the command it answers
                    while (held.size > 1) held.removeAt(0)
                    begin = held.firstOrNull()?.first?.start ?: f.start
                    out += Event.Begin(++number, begin)
                }
                for ((h, b) in held) put(h, b)
                held.clear()
                unanswered.clear()
                put(f, bytes)
            } else if (!open) {
                held.clear()
                held += f to bytes
            } else if (f.isPoll(held.isNotEmpty())) {
                held += f to bytes
                val key = f.data.toList()
                val n = (unanswered[key] ?: 0) + 1
                unanswered[key] = n
                if (n == 3) {
                    flush()
                    out += close()
                    while (held.size > 1) held.removeAt(0)
                }
            } else {
                for ((h, b) in held) put(h, b)
                held.clear()
                unanswered.clear()
                put(f, bytes)
            }
        }
        flush()
        return out
    }

    /** At the end of the capture. Null if no transaction was going on */
    fun finish(): Event.End? = if (open) close() else null

    private fun close(): Event.End {
        open = false
        unanswered.clear()
        return Event.End(number, begin, last, frames)
    }
}
