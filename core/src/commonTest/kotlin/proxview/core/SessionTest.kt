package proxview.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import proxview.core.log.Session

class SessionTest {
    private val trace = ByteArray(300) { it.toByte() }        // line ends are in it as well
    private val session = Session(
        trace, "hf-1.trace", "two\nlines, \\n and = and \u00E4", "TIMELINE", -12.5 to 1.0e9, 7, null, 3, 0,
        listOf(Session.Line("120000", "Connected = yes", false), Session.Line("120001", "too strong", true)),
    )

    @Test
    fun thereAndBack() {
        val s = assertNotNull(Session.read(session.write()))
        assertContentEquals(trace, s.trace)
        assertEquals(session.note, s.note)
        assertEquals("hf-1.trace", s.capture)
        assertEquals(-12.5 to 1.0e9, s.span)
        assertEquals(7, s.frame)
        assertNull(s.apdu)
        assertEquals(3, s.lostFrames)
        assertEquals(listOf("Connected = yes" to false, "too strong" to true), s.log.map { it.text to it.warning })
    }

    @Test
    fun others() {
        val d = session.write()
        assertNull(Session.read(d.copyOf(d.size - 1)))
        assertNull(Session.read(d.copyOf(30)))
        assertNull(Session.read(trace))
        assertNull(Session.read(ByteArray(0)))
        // keys of a later version
        val text = "ProxView session 1\nnew=1\nspan=x\ntrace-bytes=1\n\n".encodeToByteArray() + 5
        assertNull(assertNotNull(Session.read(text)).span)
    }
}
