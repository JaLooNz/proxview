package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.live.CaptureModel
import proxview.core.live.FieldChange
import proxview.core.live.Row
import proxview.core.log.Session as Saved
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
        assertEquals(listOf(FieldChange(0x10, true, 5200), FieldChange(0x20, false, 70)), c)
        assertEquals("5.2 V", c[0].volts)
        // the byte that fills up a USB packet, another firmware, a part missing
        for (h in listOf("", "00", "4602100000000882", "4702100000000882200000000700")) assertTrue(FieldChange.of(h.unhex()).isEmpty())
    }

    @Test
    fun comesAndGoes() {
        val m = CaptureModel()
        m.addField(listOf(FieldChange(100, false, 50), FieldChange(500, true, 5000)))
        val s = Session()
        s.t = 70_000
        s.open(0)
        m.add(s.out)
        m.addField(listOf(FieldChange(s.t + 1000, true, 7000), FieldChange(s.t + 9000, false, 60)))
        assertEquals(listOf("off", "on", "WUPA", "ATQA", "off"), kinds(m))
        assertEquals(4, m.field.size)
        assertEquals(400L, (m.rows[1] as Row.FieldRow).after)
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
            m.addField(listOf(FieldChange(s.t - 70_000, true, 5000)))
            m.add(s.out)
            m.addField(listOf(FieldChange(s.t + 20_000, false, 50)))
        }
        m.finish()
        assertEquals(listOf("on", "5 polls 5"), kinds(m))
    }

    /** The time of the device starts over. */
    @Test
    fun wraps() {
        val m = CaptureModel()
        val top = 0x100000000L
        m.addField(listOf(FieldChange(top - 100, true, 5000), FieldChange(200, false, 50), FieldChange(top / 2, true, 5000), FieldChange(top - 5, false, 5), FieldChange(7, true, 5000)))
        assertEquals(listOf(top - 100, top + 200, top + top / 2, 2 * top - 5, 2 * top + 7), m.field.map { it.at })
    }

    @Test
    fun session() {
        val live = CaptureModel()
        val s = Session()
        live.addField(listOf(FieldChange(100, true, 5000)))
        s.t = 50_000
        s.open(0)
        s.reader("E080")
        live.add(s.out)
        live.addField(listOf(FieldChange(s.t + 500, false, 0)))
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
}
