package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.live.CaptureModel
import proxview.core.trace.CardType

class VisitFileTest {
    /** All three types in one capture of the simulated device. */
    @Test
    fun allTypes() {
        val m = CaptureModel().also { it.add(javaClass.getResource("/session.trace")!!.readBytes()) }
        assertEquals(5, m.visits.size)
        assertEquals(CardType.entries.toSet(), m.visits.map { it.type }.toSet())
        for (v in m.visits) assertTrue(v.start < v.end)
        for (v in m.visits) if (v.type == CardType.F) assertEquals(16, v.id.length)
    }
}
