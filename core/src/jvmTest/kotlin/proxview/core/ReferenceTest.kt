package proxview.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.log.Export
import proxview.core.log.ExportFormat
import proxview.core.timing.Standard
import proxview.core.timing.TimingRules
import proxview.core.trace.TraceParser

internal fun resource(name: String): ByteArray = ReferenceTest::class.java.getResourceAsStream("/$name")!!.readBytes()

/** Against the desktop client. */
class ReferenceTest {
    private val trace = resource("session.trace")

    @Test
    fun frameListIsTheDesktopClients() {
        // the desktop client says more about FeliCa frames, what is left out here is their name
        fun table(d: ByteArray) = d.decodeToString().trim().lines().drop(1).map { l ->
            l.split(';').let { if (it[4] == "F") it.filterIndexed { i, _ -> i != 2 }.joinToString(";") else l }
        }
        assertContentEquals(table(resource("session.csv")), table(Export.convert(trace, ExportFormat.CSV)))
    }

    @Test
    fun recordsInPieces() {
        val whole = TraceParser().parse(trace)
        val parser = TraceParser()
        val pieces = trace.toList().chunked(7).flatMap { parser.parse(it.toByteArray()) }
        assertEquals(whole.size, pieces.size)
        assertEquals(0, parser.pending)
        whole.zip(pieces).forEach { (a, b) -> assertContentEquals(a.data, b.data) }
    }

    /** `trace check` finds two breaches of the EMV times here, a guard time and a start-up frame guard time. */
    @Test
    fun timing() {
        val rules = TimingRules()
        val broken = Export.frames(trace).flatMap(rules::next).filter { !it.met }
        assertEquals(listOf(Standard.EMV, Standard.EMV), broken.map { it.standard }, broken.joinToString { it.text() })
        assertTrue(broken.any { "guard time before a poll" in it.rule })
        assertTrue(broken.any { "start-up" in it.rule })
    }

    @Test
    fun recordsWrittenAgain() {
        assertContentEquals(trace, TraceParser().parse(trace).fold(ByteArray(0)) { a, r -> a + r.write() })
    }

    @Test
    fun otherFormats() {
        val n = Export.frames(trace).size
        assertEquals(n, Export.convert(trace, ExportFormat.JSON).decodeToString().trim().lines().size)
        assertTrue("ATTRIB" in Export.convert(trace, ExportFormat.TEXT).decodeToString())
    }
}
