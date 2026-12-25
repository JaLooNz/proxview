package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import proxview.core.live.CaptureModel
import proxview.core.replay.Replay
import proxview.core.replay.ReplayStep
import proxview.core.log.Export
import proxview.core.log.ExportFormat
import proxview.core.trace.CardType

/** Replay scripts built from recordings of real cards. See resources/README.md */
class ReplayTest {
    private fun steps(name: String): List<ReplayStep> {
        val m = CaptureModel()
        m.add(resource("recorded/$name.trace"))
        m.finish()
        return Replay.ofRows(m.apdus)
    }

    @Test
    fun pairsCommandsWithAnswers() {
        val s = steps("hf_mfdes_sniff")
        assertTrue(s.isNotEmpty())
        // every step has both sides and a gap that is not negative
        assertTrue(s.all { it.command.isNotEmpty() && it.answer.isNotEmpty() && it.gapFc >= 0 })
        assertTrue(s.all { it.type == CardType.A })
    }

    @Test
    fun paymentHasLongGaps() {
        // the phone payment made the card think; some answers are well over a millisecond
        val s = steps("hf_visa_apple_transit_bypass")
        assertTrue(s.any { it.longGap }, "expected at least one gap over a millisecond")
    }

    @Test
    fun encodeDecodeRoundTrips() {
        for (n in listOf("hf_mfdes_sniff", "hf_visa_apple_transit_bypass", "hf_mfp_mad_sl3")) {
            val s = steps(n)
            val back = Replay.decode(Replay.encode(s))!!.steps
            assertEquals(s.size, back.size)
            for (i in s.indices) {
                assertEquals(s[i].type, back[i].type)
                assertEquals(s[i].gapFc, back[i].gapFc)
                assertTrue(s[i].command.contentEquals(back[i].command))
                assertTrue(s[i].answer.contentEquals(back[i].answer))
            }
        }
    }

    @Test
    fun exportFormatProducesAScript() {
        val trace = resource("recorded/hf_mfdes_sniff.trace")
        val bytes = Export.convert(trace, ExportFormat.REPLAY)
        val back = Replay.decode(bytes)!!
        assertEquals(steps("hf_mfdes_sniff").size, back.steps.size)
        // the export carries the activation so a host can bring the card up
        assertNotNull(back.activation)
        assertTrue(back.activation!!.ats.isNotEmpty())
    }

    @Test
    fun notAScript() {
        assertEquals(null, Replay.decode(byteArrayOf(1, 2, 3)))
    }
    @Test
    fun activationIsExtracted() {
        val m = CaptureModel().apply { add(resource("recorded/hf_mfdes_sniff.trace")); finish() }
        val frames = m.rows.filterIsInstance<proxview.core.live.Row.FrameRow>().map { it.frame }
        val a = Replay.activationOf(frames, m.apdus.map { it.apdu })!!
        assertEquals(proxview.core.trace.CardType.A, a.type)
        assertTrue(a.uid.size == 4 || a.uid.size == 7 || a.uid.size == 10)
        assertTrue(a.ats.isNotEmpty())

        val b = CaptureModel().apply { add(resource("recorded/hf_14b_cryptorf_select.trace")); finish() }
        val bf = b.rows.filterIsInstance<proxview.core.live.Row.FrameRow>().map { it.frame }
        val ba = Replay.activationOf(bf, b.apdus.map { it.apdu })!!
        assertEquals(proxview.core.trace.CardType.B, ba.type)
        assertTrue(ba.atqb.isNotEmpty())
    }

    @Test
    fun scriptRoundTripsWithActivation() {
        val m = CaptureModel().apply { add(resource("recorded/hf_mfdes_sniff.trace")); finish() }
        val frames = m.rows.filterIsInstance<proxview.core.live.Row.FrameRow>().map { it.frame }
        val script = Replay.scriptOf(frames, m.apdus.map { it.apdu })
        val back = Replay.decode(Replay.encode(script))!!
        assertEquals(script.steps.size, back.steps.size)
        assertTrue(back.activation!!.uid.contentEquals(script.activation!!.uid))
        assertTrue(back.activation!!.ats.contentEquals(script.activation!!.ats))
        assertEquals(script.activation!!.sak, back.activation!!.sak)
    }
}
