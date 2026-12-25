package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.live.CaptureModel
import proxview.core.live.Visit
import proxview.core.trace.CardType

class VisitTest {
    private fun Session.short(uid: String, gap: Int = 70_000) {
        open(gap)
        reader("9370$uid" + "00")
        card("20")
    }

    private fun Session.long(gap: Int = 70_000) {
        open(gap)
        reader("93708804112200")
        card("04")
        reader("95703344556600")
        card("20")
    }

    private fun Session.payment() {
        reader("E080")
        card("0578809002")
        reader("0200A404000E325041592E5359532E444446303100")
        card("026F0A8408A0000000000000019000")
        reader("0300A4040007A000000003101000")
        card("036F128407A0000000031010A50750054445424954" + "9000")
        reader("0280AE800002112200")
        card("0277049F2701809000")
        reader("0300B2010C00")
        card("036A83")
        reader("C2")
        card("C2")
    }

    private fun model(s: Session) = CaptureModel().also { it.add(s.out); it.finish() }

    @Test
    fun paymentAndAccess() {
        val s = Session()
        s.long()
        s.payment()
        s.short("11223344", 1_000_000)
        s.reader("3004")
        val m = model(s)
        assertEquals(2, m.visits.size, "${m.visits}")
        val (a, b) = m.visits
        assertEquals("04112233445566", a.id)
        assertEquals(listOf(Visit.Application("A0000000031010", "DEBIT")), a.applications)
        assertEquals("Online approval asked for", a.decision)
        assertEquals(4, a.apdus)
        assertEquals(1, a.refused)
        assertEquals("11223344", b.id)
        assertEquals(CardType.A, b.type)
        assertEquals(0, b.apdus)
        // each frame belongs to one of them
        assertEquals(m.frames, a.frames + b.frames)
        assertTrue(a.end < b.start)
        assertEquals(s.t.toLong(), b.end)
    }

    @Test
    fun sameCardAgain() {
        val s = Session()
        repeat(4) { s.short("11223344") }
        s.short("55667788")
        s.short("11223344")
        // after a while it is a new visit
        s.short("11223344", 20_000_000)
        assertEquals(listOf("11223344" to 4, "55667788" to 1, "11223344" to 1, "11223344" to 1), model(s).visits.map { it.id to it.activations })
    }

    @Test
    fun randomNumber() {
        val s = Session()
        s.short("08123456")
        assertTrue(model(s).visits.single().random)
        // seven bytes are never random, whatever they begin with
        s.long()
        assertTrue(!model(s).visits.last().random)
    }

    /** Polls without an answer are no card, and a capture can begin in the middle. */
    @Test
    fun noneAndMiddle() {
        val s = Session()
        repeat(5) { s.poll("52", 70_000) }
        assertTrue(model(s).visits.isEmpty())
        val t = Session()
        t.open(0)
        t.reader("E080")
        t.card("0578809002")
        t.reader("0200B0000010")
        t.card("029000")
        val v = model(t).visits.single()
        assertEquals("", v.id)
        assertEquals(1, v.apdus)
        assertEquals(6, v.frames)
    }
}
