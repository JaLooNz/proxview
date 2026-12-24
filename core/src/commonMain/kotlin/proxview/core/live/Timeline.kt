package proxview.core.live

import proxview.core.timing.TimingWindow
import proxview.core.trace.CardType
import proxview.core.trace.Frame

/** The part of the capture that is on the screen, in carrier periods. */
data class TimeSpan(val from: Double, val to: Double) {
    val length get() = to - from

    fun zoom(factor: Double, at: Double): TimeSpan {
        val n = (length * factor).coerceIn(SMALLEST, LARGEST)
        val part = if (length > 0) (at - from) / length else 0.5
        return TimeSpan(at - part * n, at + (1 - part) * n)
    }

    fun move(by: Double) = TimeSpan(from + by, to + by)

    companion object {
        const val PERIODS_PER_US = 13.56
        const val SMALLEST = 20 * PERIODS_PER_US
        const val LARGEST = 3600e6 * PERIODS_PER_US

        /** With some room on both sides. */
        fun around(from: Long, to: Long): TimeSpan {
            val room = maxOf((to - from) * 0.05, 100 * PERIODS_PER_US)
            return TimeSpan(from - room, to + room)
        }
    }
}

/** A bar. `row` is the key of the frame's row or the APDU's. */
class Bar(val key: Int, val type: CardType, val start: Long, val end: Long, val response: Boolean, val label: String, val bad: Boolean, val limits: List<TimingWindow>)

class Tick(val at: Double, val label: String)

/** Finds what is to be drawn. The bars have to be in the order of their start. */
object Timeline {
    /** The bars within `span`, those that would lie on the same pixel put together. */
    fun visible(bars: List<Bar>, span: TimeSpan, pixels: Int): List<Bar> {
        val out = ArrayList<Bar>()
        val pixel = span.length / maxOf(1, pixels)
        var i = firstAfter(bars, span.from)
        val last = arrayOfNulls<Bar>(2)
        while (i < bars.size && bars[i].start <= span.to) {
            val b = bars[i++]
            val side = if (b.response) 1 else 0
            val p = last[side]
            if (p != null && b.end - p.start < pixel) continue
            last[side] = b
            out += b
        }
        return out
    }

    /** All bars that touch `span` and the ones next to them, null if there are more than `most`. */
    fun touching(bars: List<Bar>, span: TimeSpan, most: Int): List<Bar>? {
        val from = maxOf(0, firstAfter(bars, span.from) - 1)
        var to = from
        while (to < bars.size && bars[to].start <= span.to) if (++to - from > most) return null
        return bars.subList(from, minOf(bars.size, to + 1)).toList()
    }

    // one before it as well, it can reach into the span
    private fun firstAfter(bars: List<Bar>, from: Double): Int {
        var lo = 0
        var hi = bars.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (bars[mid].end < from) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** The bar at a point, or the nearest one within `slack`. */
    fun hit(bars: List<Bar>, at: Double, response: Boolean, slack: Double): Bar? {
        var best: Bar? = null
        var distance = slack
        var i = firstAfter(bars, at - slack)
        while (i < bars.size && bars[i].start <= at + slack) {
            val b = bars[i++]
            if (b.response != response) continue
            val d = maxOf(b.start - at, at - b.end, 0.0)
            if (d <= distance) {
                distance = d
                best = b
            }
        }
        return best
    }

    /** Round times for the axis, `count` of them at most. */
    fun ticks(span: TimeSpan, count: Int): List<Tick> {
        val us = span.length / TimeSpan.PERIODS_PER_US
        var step = 1.0
        while (us / step > count) step *= if (step.toString().trimStart('0', '.').first() == '2') 2.5 else 2.0
        val first = kotlin.math.ceil(span.from / TimeSpan.PERIODS_PER_US / step).toLong()
        val last = kotlin.math.floor(span.to / TimeSpan.PERIODS_PER_US / step).toLong()
        return (first..last).map { Tick(it * step * TimeSpan.PERIODS_PER_US, time((it * step).toLong(), step.toLong())) }
    }

    /** A length of time, short. */
    fun length(periods: Double): String {
        val us = periods / TimeSpan.PERIODS_PER_US
        return when {
            us < 1000 -> "${us.toLong()} us"
            us < 1_000_000 -> "${(us / 100).toLong() / 10.0} ms"
            else -> "${(us / 100_000).toLong() / 10.0} s"
        }
    }

    private fun time(us: Long, step: Long): String = when {
        step < 1000 -> "${decimals(us, 1000)} ms"
        else -> "${decimals(us / 1000, 1000)} s"
    }

    private fun decimals(v: Long, unit: Long): String {
        val a = if (v < 0) -v else v
        return (if (v < 0) "-" else "") + a / unit + "." + (a % unit).toString().padStart(3, '0')
    }

    fun frameBar(row: Row.FrameRow): Bar {
        val f: Frame = row.frame
        return Bar(row.key, f.type, f.start, f.end, f.response, row.text.title, row.late, row.limits)
    }

    fun apduBar(row: ApduRow) = Bar(row.key, row.apdu.type, row.apdu.start, row.apdu.end, row.apdu.response, row.text.title, row.text.error, emptyList())
}
