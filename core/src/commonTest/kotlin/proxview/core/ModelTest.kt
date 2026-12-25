package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import proxview.core.apdu.Tlv
import proxview.core.live.CaptureModel
import proxview.core.live.Row
import proxview.core.live.TimeSpan
import proxview.core.live.Timeline
import proxview.core.timing.Standard
import proxview.core.trace.Crc
import proxview.core.trace.hex
import proxview.core.trace.unhex

/** Writes trace records with the times a real session has. */
internal class Session {
    var out = ByteArray(0)
    var t = 0L

    fun frame(response: Boolean, hex: String, gap: Int, crc: Boolean = true, short: Boolean = false) {
        var d = hex.unhex()
        if (crc) {
            val c = Crc.A.of(d)
            d += byteArrayOf((c shr 8).toByte(), c.toByte())
        }
        t += gap
        val duration = if (short) 1000 else (d.size * 9 + 1) * 128
        val field = d.size or if (response) 0x8000 else 0
        out += byteArrayOf(t.toByte(), (t shr 8).toByte(), (t shr 16).toByte(), (t shr 24).toByte(), duration.toByte(), (duration shr 8).toByte(), field.toByte(), (field shr 8).toByte())
        out += d
        out += ByteArray((d.size - 1) / 8 + 1) { b ->
            (0..7).sumOf { i -> if (b * 8 + i < d.size && d[b * 8 + i].countOneBits() % 2 == 0) 0x80 shr i else 0 }.toByte()
        }
        t += duration
    }

    fun poll(hex: String, gap: Int) = frame(false, hex, gap, crc = false, short = true)

    fun open(gap: Int) {
        poll("52", gap)
        frame(true, "0400", 1236, crc = false)
    }

    fun reader(hex: String, gap: Int = 9000) = frame(false, hex, gap)
    fun card(hex: String, gap: Int = 9 * 128 + 84 + 20 * 128) = frame(true, hex, gap)
}

class ModelTest {
    private fun session() = Session().apply {
        open(0)
        reader("E080", 9000)
        card("0578809002")
        reader("0200A404000E325041592E5359532E444446303100")
        card("026F108408A0000000000000019000".replace("6F10", "6F0A"))
        reader("13" + "80A8000002")                                             // chained
        card("A3")
        reader("028300" + "00")
        card("0277155A0841111111111111115F24033012319F360200019000")
    }

    @Test
    fun apdusOutOfBlocks() {
        val m = CaptureModel()
        m.add(session().out)
        assertEquals(4, m.apdus.size, m.apdus.joinToString { it.text.title })
        assertEquals("SELECT 325041592E5359532E4444463031 \"2PAY.SYS.DDF01\"", m.apdus[0].text.title)
        assertEquals("9000 OK, 12 bytes", m.apdus[1].text.title)
        assertEquals("GET PROCESSING OPTIONS", m.apdus[2].text.title)
        assertTrue(m.apdus[2].apdu.frames.last > m.apdus[2].apdu.frames.first)
        assertTrue(m.apdus[0].apdu.activation && !m.apdus[2].apdu.activation)
    }

    @Test
    fun cardNumberIsMasked() {
        fun text(show: Boolean) = CaptureModel(showCardNumbers = show).also { it.add(session().out) }.apdus.last().text.details.joinToString("\n")
        assertTrue("411111******1111" in text(false), text(false))
        assertTrue("4111111111111111" !in text(false).replace(" ", ""))
        assertTrue("4111111111111111" in text(true))
        // in the bytes as well, and exactly there
        val a = CaptureModel().also { it.add(session().out) }.apdus.last()
        val range = a.text.hidden.single()
        assertEquals("4111111111111111", a.apdu.data.hex("", range.first, range.last + 1))
    }

    @Test
    fun limitsAfterTheAts() {
        // FWI 9: 4096 << 9 periods, the frame waiting time
        val m = CaptureModel()
        val s = session()
        s.reader("03" + "00B0000010")
        s.card("03" + "9000", gap = (4096 shl 9) + 1000)
        m.add(s.out)
        val last = (m.rows.last() as Row.FrameRow)
        assertTrue(last.late)
        assertEquals(setOf(Standard.ISO, Standard.EMV), last.limits.filter { !it.met }.map { it.standard }.toSet())
        assertEquals((4096L shl 9), last.limits[0].to!! - last.limits[0].after)
        assertEquals(1, m.limitsBroken, m.rows.filterIsInstance<Row.FrameRow>().flatMap { it.limits }.filter { !it.met }.joinToString("\n") { it.text() })
    }

    @Test
    fun waitingTimeExtension() {
        val m = CaptureModel()
        val s = session()
        s.reader("03" + "00B0000010")
        s.card("F203")
        s.reader("F203")
        s.card("03" + "9000", gap = (4096 shl 9) * 2)
        m.add(s.out)
        assertEquals(0, m.limitsBroken)
        assertEquals("READ BINARY offset 0", m.apdus[4].text.title)
    }

    @Test
    fun tlv() {
        assertNull(Tlv.parse("6F05840201".unhex()))
        val t = assertNotNull(Tlv.parse("6F06840201029F3800".unhex().copyOf(8)) ?: Tlv.parse("6F04840201028800".unhex()))
        assertEquals(0x6F, t[0].tag)
        assertEquals(0x84, t[0].children[0].tag)
    }

    @Test
    fun oldRowsGo() {
        val m = CaptureModel(limit = 100)
        repeat(200) { m.add(session().out) }
        assertTrue(m.rows.size <= 100)
        assertEquals(2000, m.frames)
    }

    @Test
    fun timeline() {
        val m = CaptureModel()
        m.add(session().out)
        val bars = m.rows.filterIsInstance<Row.FrameRow>().map(Timeline::frameBar)
        val all = TimeSpan.around(m.start, m.end)
        assertEquals(bars.size, Timeline.visible(bars, all, 100_000).size)
        assertTrue(Timeline.visible(bars, all, 6).size < bars.size)
        val b = bars[4]
        assertEquals(b.key, Timeline.hit(bars, (b.start + b.end) / 2.0, b.response, 0.0)?.key)
        assertNull(Timeline.hit(bars, (b.start + b.end) / 2.0, !b.response, 0.0))
        // the point under the cursor stays where it is
        val z = all.zoom(0.5, b.start.toDouble())
        assertEquals((b.start - all.from) / all.length, (b.start - z.from) / z.length, 1e-9)
        assertTrue(Timeline.ticks(all, 8).size in 3..8)
        assertEquals("0.000 ms", Timeline.ticks(TimeSpan(-100.0, 5000.0), 8).first().label)
    }
}
