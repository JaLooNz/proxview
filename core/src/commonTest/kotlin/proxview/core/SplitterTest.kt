package proxview.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import proxview.core.log.Export
import proxview.core.log.TransactionSplitter
import proxview.core.log.TransactionSplitter.Event

class SplitterTest {
    private fun ms(n: Int) = n * 13560

    private fun Session.transaction(gap: Int) {
        open(gap)
        reader("E080")
        card("0578809002")
        reader("0200A4040000")
        card("029000")
    }

    /** The files, one for each transaction. */
    private fun cut(trace: ByteArray, piece: Int = trace.size, pause: Int = 1000): List<ByteArray> {
        val s = TransactionSplitter(pause)
        val out = ArrayList<ByteArray>()
        val ends = ArrayList<Event.End>()
        for (p in trace.toList().chunked(piece)) for (e in s.add(p.toByteArray())) when (e) {
            is Event.Begin -> out += ByteArray(0)
            is Event.Data -> out[out.lastIndex] += e.records
            is Event.End -> ends += e
        }
        s.finish()?.let { ends += it }
        assertNull(s.finish())
        assertEquals(out.size, ends.size)
        out.zip(ends).forEach { (d, e) -> assertEquals(Export.frames(d).size, e.frames) }
        return out
    }

    @Test
    fun cutAtAPause() {
        val s = Session()
        s.transaction(0)
        val first = s.out
        s.transaction(ms(1500))
        val both = cut(s.out)
        assertEquals(2, both.size)
        assertContentEquals(first, both[0])
        assertContentEquals(s.out, both[0] + both[1])
        assertEquals(1, cut(s.out, pause = 3000).size)
        assertEquals(2, cut(s.out, piece = 5).size)
    }

    @Test
    fun cutWhenTheCardIsGone() {
        val s = Session()
        repeat(20) { s.poll("52", ms(20)) }
        s.transaction(ms(20))
        repeat(5) { s.poll("52", ms(20)) }
        s.transaction(ms(20))
        val both = cut(s.out)
        assertEquals(listOf(6, 6), both.map { Export.frames(it).size })
        assertEquals(listOf("WUPA", "ATQA", "RATS", "ATS", "I-block", "I-block"), Export.frames(both[1]).map { it.name })
    }

    /** An EMV reader polls for type B as well before it goes on with the type A card. */
    @Test
    fun pollingForOtherTypesDoesNotCut() {
        val s = Session()
        s.open(0)
        s.reader("5000")
        s.frame(false, "050008F9BF", ms(6), crc = false)
        s.transaction(ms(6))
        assertEquals(1, cut(s.out).size)
        assertContentEquals(s.out, cut(s.out)[0])
    }

    @Test
    fun onlyPolling() {
        val s = Session()
        repeat(50) { s.poll("26", ms(20)) }
        assertEquals(0, cut(s.out).size)
    }
}
