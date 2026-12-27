package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import proxview.core.live.ApduTree
import proxview.core.live.CaptureModel

class ApduTreeTest {
    private fun Session.activate(uid: String, gap: Int = 70_000) {
        open(gap)
        reader("9370$uid" + "00")
        card("20")
        reader("E080")
        card("0578809002")
    }

    private fun tree(s: Session) = CaptureModel().also { it.add(s.out); it.finish() }.let { ApduTree.of(it.apdus, it.visits) }

    private fun ApduTree.titles() = groups.map { g -> g.visit?.id to g.exchanges.map { it.command?.text?.title to it.response?.text?.title } }

    @Test
    fun byCardAndCommand() {
        val s = Session()
        s.activate("11223344")
        s.reader("0200B0000010")
        s.card("029000")
        s.reader("0300B0000110")
        s.card("036A82")
        s.activate("55667788", 1_000_000)
        s.reader("0200B0000210")
        s.card("029000")
        val t = tree(s)
        assertEquals(
            listOf<Pair<String?, List<Pair<String?, String?>>>>(
                "11223344" to listOf("READ BINARY offset 0" to "9000 OK", "READ BINARY offset 1" to "6A82 File or application not found"),
                "55667788" to listOf("READ BINARY offset 2" to "9000 OK"),
            ),
            t.titles(),
        )
        for (g in t.groups) for (e in g.exchanges) {
            assertEquals(e.response, t.partner(e.command!!.key))
            assertEquals(e.command, t.partner(e.response!!.key))
            assertEquals(g, t.groupOf(e.response!!.key))
            assertEquals(e.command!!.key, e.key)
        }
        assertNull(t.partner(-5))
    }

    /** A command that the card left alone does not take the response of the next one, nor that of another card. */
    @Test
    fun silentCard() {
        val s = Session()
        s.activate("11223344")
        s.reader("0200B0000010")
        s.reader("0300B0000110")
        s.card("039000")
        s.reader("0200B0000210")
        s.activate("55667788", 1_000_000)
        s.reader("0200B0000310")
        s.card("029000")
        val t = tree(s)
        assertEquals(
            listOf(listOf("READ BINARY offset 0" to null, "READ BINARY offset 1" to "9000 OK", "READ BINARY offset 2" to null), listOf("READ BINARY offset 3" to "9000 OK")),
            t.titles().map { it.second },
        )
        assertNull(t.partner(t.groups[0].exchanges[0].key))
    }

    /** The capture began between a command and its response. */
    @Test
    fun beginsInTheMiddle() {
        val s = Session()
        s.card("029000")
        s.reader("0300B0000110")
        s.card("039000")
        val t = tree(s)
        assertEquals(listOf(null to "9000 OK", "READ BINARY offset 1" to "9000 OK"), t.titles().single().second)
        assertNull(t.partner(t.groups[0].exchanges[0].key))
        assertEquals(emptyList(), ApduTree.of(emptyList(), emptyList()).groups)
    }
}
