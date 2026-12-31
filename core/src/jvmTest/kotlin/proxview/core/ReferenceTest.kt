package proxview.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.log.Export
import proxview.core.log.ExportFormat
import proxview.core.timing.Standard
import proxview.core.timing.TimingRules
import proxview.core.trace.CardType
import proxview.core.trace.TraceParser
import proxview.core.trace.TraceRecord

internal fun resource(name: String): ByteArray = ReferenceTest::class.java.getResourceAsStream("/$name")!!.readBytes()

/** Against the desktop client. */
class ReferenceTest {
    private val trace = resource("session.trace")

    @Test
    fun frameListIsTheDesktopClients() {
        fun table(d: ByteArray) = d.decodeToString().trim().lines().drop(1).map { it.trimEnd('\r') }
        // Where the desktop client is wrong: the answer of a FeliCa card is its command + 1. 0x23 answers 0x22, and 0x03
        // the REQUEST SERVICE before it, encrypted after AUTHENTICATION2, which the client takes for a SEAC write
        val clientWrong = mapOf("24" to "GET CONTAINER ISSUE INFORMATION RES", "50" to "REQUEST SERVICE RES")
        val expected = table(resource("session.csv")).map { l ->
            val f = l.split(';')
            clientWrong[f[0]]?.let { name -> (f.take(2) + name + f.drop(3)).joinToString(";") } ?: l
        }
        assertContentEquals(expected, table(Export.convert(trace, ExportFormat.CSV)))
    }

    /** Test tools read the version and the time out of the first line: the client's, with another writer */
    @Test
    fun firstLineIsTheDesktopClients() {
        val client = resource("session.csv").decodeToString().lines().first()
        val ours = Export.convert(trace, ExportFormat.CSV, "hf-20261224-071842").decodeToString().lines().first()
        assertEquals(client.replace("Proxmark3", "ProxView"), ours)
        assertEquals("1999-01-02-03-04-05", Export.csvStamp("hf-19990102-030405"))
        assertEquals("my capture", Export.csvStamp("my capture"))
    }

    /**
     * A poll of a Calypso reader, B′: a CRC_B and no REQB, then a byte without a CRC. Type B, their times say so too: 774 µs
     * for 6 bytes, 302 µs for one. The client keeps type A there, it switches only on REQB
     */
    @Test
    fun typeBWithoutReqb() {
        fun us(t: Double) = (t * 13.56).toLong()
        val records = listOf(
            TraceRecord(0, us(73.2).toInt(), false, byteArrayOf(0x52), byteArrayOf(0)),
            TraceRecord(us(10_000.0), us(774.1).toInt(), false, "010B3F80A178".hexToByteArray(), ByteArray(1)),
            TraceRecord(us(20_000.0), us(302.1).toInt(), false, byteArrayOf(0x0A), byteArrayOf(0)),
        )
        val types = Export.frames(records.fold(ByteArray(0)) { a, r -> a + r.write() }).map { it.type }
        assertEquals(listOf(CardType.A, CardType.B, CardType.B), types)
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

    /** Two breaches of the EMV times, a guard time and a start-up frame guard time. */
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
