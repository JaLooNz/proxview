package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.live.CaptureModel
import proxview.core.live.FieldChange
import proxview.core.live.Row
import proxview.core.log.FieldFile
import proxview.core.log.Session as Saved
import proxview.core.trace.Phase
import proxview.core.trace.unhex

class FieldTest {
    private fun kinds(m: CaptureModel) = m.rows.map {
        when (it) {
            is Row.FieldRow -> if (it.change.on) "on" else "off"
            is Row.PollRow -> "${it.count} polls ${it.fieldOffs}"
            is Row.FrameRow -> it.frame.name
            else -> "?"
        }
    }

    @Test
    fun packets() {
        val c = FieldChange.of("4602 10000000 0882 20000000 0700 00".replace(" ", "").unhex())
        assertEquals(listOf(FieldChange(0x10, true, 520), FieldChange(0x20, false, 7)), c)
        // the byte that fills up a USB packet, another firmware, a part missing
        for (h in listOf("", "00", "4602100000000882", "4702100000000882200000000700")) assertTrue(FieldChange.of(h.unhex()).isEmpty())
    }

    @Test
    fun comesAndGoes() {
        val m = CaptureModel()
        m.addField(listOf(FieldChange(100, false, 7), FieldChange(500, true, 520)))
        val s = Session()
        s.t = 70_000
        s.open(0)
        m.add(s.out)
        m.addField(listOf(FieldChange(s.t + 1000, true, 520), FieldChange(s.t + 9000, false, 7)))
        assertEquals(listOf("off", "on", "WUPA", "ATQA", "off"), kinds(m))
        assertEquals(4, m.field.size)
        assertEquals(null, (m.rows[1] as Row.FieldRow).after)
        assertEquals(s.t + 8500, (m.rows[4] as Row.FieldRow).after)
        assertEquals(100L, m.start)
        assertEquals(s.t + 9000, m.end)
    }

    /** A reader without a card that turns its field off between the commands. */
    @Test
    fun polling() {
        val m = CaptureModel()
        val s = Session()
        repeat(5) {
            s.out = ByteArray(0)
            s.poll("52", 200_000)
            m.addField(listOf(FieldChange(s.t - 70_000, true, 520)))
            m.add(s.out)
            m.addField(listOf(FieldChange(s.t + 20_000, false, 7)))
        }
        m.finish()
        assertEquals(listOf("on", "5 polls 5"), kinds(m))
    }

    /** The time of the device starts over. */
    @Test
    fun wraps() {
        val m = CaptureModel()
        val top = 0x100000000L
        m.addField(listOf(FieldChange(top - 100, true, 520), FieldChange(200, false, 7), FieldChange(top / 2, true, 520), FieldChange(top - 5, false, 7), FieldChange(7, true, 520)))
        assertEquals(listOf(top - 100, top + 200, top + top / 2, 2 * top - 5, 2 * top + 7), m.field.map { it.at })
    }

    @Test
    fun session() {
        val live = CaptureModel()
        val s = Session()
        live.addField(listOf(FieldChange(100, true, 520)))
        s.t = 50_000
        s.open(0)
        s.reader("E080")
        live.add(s.out)
        live.addField(listOf(FieldChange(s.t + 500, false, 7)))
        live.finish()
        val again = Saved.read(Saved(s.out, field = live.field).write())!!
        assertEquals(live.field, again.field)
        val m = CaptureModel()
        m.loadField(again.field)
        m.add(again.trace)
        m.finish()
        assertEquals(kinds(live), kinds(m))
        assertEquals(live.field, m.field)
    }

    private val ms = 13560L

    private fun off(length: Long): Row.FieldRow {
        val m = CaptureModel()
        m.addField(listOf(FieldChange(0, true, 500), FieldChange(100 * ms, false, 7), FieldChange(100 * ms + length, true, 500)))
        return m.rows.last() as Row.FieldRow
    }

    @Test
    fun limitsOfTheFieldOff() {
        // to ISO and to EMV
        fun met(tenths: Long) = off(tenths * ms / 10).limits.map { it.met }
        assertEquals(listOf(false, false), met(40))
        assertEquals(listOf(true, true), met(51))
        assertEquals(listOf(true, true), met(100))
        assertEquals(listOf(true, true), met(120))          // too long for a reset, but no card was there: a suspend
        assertEquals("field off, suspend", off(12 * ms).limits[1].rule)
        assertEquals(listOf(true, true), met(150))
        assertEquals("field off, power-off", off(20 * ms).limits[1].rule)
        assertEquals(100 * ms, off(ms).limits[0].after)
        // it was on: no limits
        assertTrue(CaptureModel().also { it.addField(listOf(FieldChange(0, true, 5), FieldChange(9, false, 5))) }.rows.all { (it as Row.FieldRow).limits.isEmpty() })
    }

    @Test
    fun firstCommand() {
        fun broken(wait: Long): Int {
            val m = CaptureModel()
            m.addField(listOf(FieldChange(0, false, 5), FieldChange(1000, true, 500)))
            val s = Session()
            s.t = 1000
            s.open(wait.toInt())
            m.add(s.out)
            return (m.rows[2] as Row.FrameRow).limits.count { !it.met }
        }
        assertEquals(2, broken(3 * ms))
        assertEquals(0, broken(6 * ms))
        assertEquals(1, broken(30 * ms))
        // it was on before the capture began
        val s = Session()
        s.open(1000)
        val m = CaptureModel()
        m.addField(listOf(FieldChange(0, true, 500)))
        m.add(s.out)
        assertEquals(0, m.limitsBroken)
    }

    @Test
    fun phases() {
        val s = Session()
        s.open(0)
        s.reader("E080")
        s.card("0578809002")
        s.reader("0200B0000010")
        s.card("029000")
        s.reader("C2")
        s.card("C2")
        s.reader("5000")
        s.open(200_000)
        s.reader("3004")
        val m = CaptureModel().also { it.add(s.out) }
        val a = Phase.ACTIVATION
        val p = Phase.PROTOCOL
        assertEquals(listOf(a, a, a, a, p, p, p, p, null, a, a, null), m.rows.map { (it as Row.FrameRow).phase })
        assertEquals(listOf(a, p, a), m.phases.map { it.phase })
        // without a hole between them
        assertEquals(m.phases[0].to, m.phases[1].from)

        // it is over when the field goes
        val m2 = CaptureModel()
        val s2 = Session()
        s2.open(0)
        s2.reader("E080")
        s2.card("0578809002")
        m2.add(s2.out)
        m2.addField(listOf(FieldChange(s2.t + 1, true, 5), FieldChange(s2.t + 1000, false, 5)))
        s2.out = ByteArray(0)
        s2.reader("0200B0000010", 100_000)
        m2.add(s2.out)
        assertEquals(null, (m2.rows.last() as Row.FrameRow).phase)
    }

    @Test
    fun file() {
        val c = listOf(FieldChange(0, true, 520), FieldChange(5_000_000_000, false, 7))
        assertEquals("hf-1.field", FieldFile.nameFor("hf-1.trace"))
        assertEquals(c, FieldFile.read(FieldFile.write(c)))
        // the app was ended while it wrote
        assertEquals(c, FieldFile.read(FieldFile.write(c) + "77:1:".encodeToByteArray()))
        assertTrue(FieldFile.read(byteArrayOf(-1, 0, 10, 58, 58)).isEmpty())
    }

    /** A night with a reader and no card: one line, and no more bars than there is room for. */
    @Test
    fun longPolling() {
        val m = CaptureModel(limit = 100)
        val s = Session()
        repeat(2000) {
            s.out = ByteArray(0)
            s.poll("52", 200_000)
            m.addField(listOf(FieldChange(s.t - 70_000, true, 5), FieldChange(s.t + 20_000, false, 5)).map { c -> c.copy(at = c.at and 0xFFFFFFFFL) })
            m.add(s.out)
        }
        m.finish()
        assertEquals(2000, m.frames)
        assertTrue(m.rows.size < 5, "${m.rows.size}")
        assertTrue(m.frameBars.size <= 201 && m.fieldTimes.size < 500 && m.field.size <= 100, "${m.frameBars.size} ${m.fieldTimes.size}")
        assertEquals(m.frameBars.first().start, m.start)
    }
}
