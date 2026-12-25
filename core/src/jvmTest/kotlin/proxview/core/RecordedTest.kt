package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import proxview.core.live.CaptureModel
import proxview.core.live.Row
import proxview.core.trace.CardType
import proxview.core.trace.CrcState

/** Recordings of real cards and readers, made with older hardware. See resources/README.md */
class RecordedTest {
    private fun open(name: String) = CaptureModel().apply {
        add(resource("recorded/$name.trace"))
        finish()
    }

    private fun CaptureModel.listed() = rows.filterIsInstance<Row.FrameRow>()
    private fun CaptureModel.titles() = apdus.map { it.text.title }

    @Test
    fun typeBWithoutItsPollingCommand() {
        val m = open("hf_14b_xerox_info")
        assertTrue(m.listed().all { it.frame.type == CardType.B })
        assertEquals(0, m.crcErrors)
        assertEquals(0, m.visits.sumOf { it.refused })
    }

    @Test
    fun ownCommandsAreNoBlocks() {
        val b = open("hf_14a_ictel_info")
        assertEquals(8, b.listed().count { it.frame.type == CardType.B && it.frame.crc == CrcState.OK })
        assertTrue(b.apdus.isEmpty())
        val a = open("hf_14a_mfuc")
        assertTrue(a.apdus.isEmpty())
        assertTrue(a.listed().any { it.text.title == "AUTHENTICATE" })
    }

    @Test
    fun answersThatBeginWithTheirStatus() {
        val m = open("hf_mfp_mad_sl3")
        assertEquals(listOf("FIRST AUTHENTICATION, key 4000", "90 OK, 16 bytes", "AUTHENTICATION, part 2", "90 OK, 32 bytes", "READ, block 0", "90 OK, 24 bytes"), m.titles().take(6))
        assertFalse(m.apdus.any { it.text.error })
        assertTrue("SELECT APPLICATION (native 5A)" in open("hf_mfdes_sniff").titles())
    }

    @Test
    fun paymentKeepsTheLimits() {
        val m = open("hf_visa_apple_transit_bypass")
        assertEquals(0, m.limitsBroken)
        assertEquals("Online approval asked for", m.visits.single().decision)
        // this reader is none for payments, and too quick for one
        val limits = open("hf_seos_sniff_fc54_cn64001").listed().flatMap { it.limits }.filter { !it.met }
        assertEquals(setOf("EMV reader goes on"), limits.map { "${it.standard.label} ${it.rule}" }.toSet())
    }

    @Test
    fun otherKindsOfCards() {
        assertTrue(open("hf_iclass_sniff").foreign)
        for (n in listOf("hf_14b_xerox_info", "hf_14a_ictel_info", "hf_mfdes_sniff", "hf_14a_mfuc")) assertFalse(open(n).foreign)
    }
}
