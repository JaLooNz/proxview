package proxview.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.conformance.Conformance
import proxview.core.conformance.Suite
import proxview.core.conformance.Verdict
import proxview.core.live.CaptureModel

/** The digital conformance tests over recordings of real cards. See resources/README.md */
class ConformanceTest {
    private fun eval(name: String) = Conformance.evaluate(CaptureModel().apply {
        add(resource("recorded/$name.trace")); finish()
    })

    private fun one(results: List<proxview.core.conformance.TestResult>, id: String) = results.first { it.id == id }

    @Test
    fun bothSuitesAlwaysListed() {
        val r = eval("hf_visa_apple_transit_bypass")
        assertTrue(r.any { it.suite == Suite.ISO })
        assertTrue(r.any { it.suite == Suite.EMV })
        // the catalogue is the same set of ids for every capture, but for the exceptions: there the card has to do something odd
        val r2 = eval("hf_mfdes_sniff").filter { it.suite != Suite.EXCEPTION }
        assertEquals(r.map { it.id }.toSet(), r2.map { it.id }.toSet())
    }

    @Test
    fun realPaymentPasses() {
        val r = eval("hf_visa_apple_transit_bypass")
        // a clean real payment: no CRC or timing failures
        assertEquals(Verdict.PASS, one(r, "ISO-FRAME-CRC").verdict)
        assertEquals(Verdict.PASS, one(r, "ISO-AC-BCC").verdict)
        assertEquals(Verdict.PASS, one(r, "EMV-ACT-L4").verdict)
        assertEquals(Verdict.PASS, one(r, "EMV-TX-DECISION").verdict)
        assertTrue(r.none { it.verdict == Verdict.FAIL })
    }

    @Test
    fun typeBRecognisedForConformance() {
        val r = eval("hf_14b_cryptorf_select")
        assertEquals(Verdict.PASS, one(r, "ISO-AC-ATQB").verdict)
        assertEquals(Verdict.NOT_OBSERVED, one(r, "ISO-AC-ATQA").verdict)
    }

    @Test
    fun activeOnlyAlwaysPresent() {
        val r = eval("hf_mfdes_sniff")
        assertTrue(r.any { it.verdict == Verdict.ACTIVE_ONLY })
        // a forced bit collision needs two cards, so it stays an active test
        assertEquals(Verdict.ACTIVE_ONLY, one(r, "ISO-AC-COLL").verdict)
    }

    @Test
    fun summaryCountsAddUp() {
        val r = eval("hf_seos_sniff_fc54_cn64001")
        assertEquals(r.size, Conformance.summary(r).values.sum())
    }

    /** In every group the tests of EMV stand in the order of its books. */
    @Test
    fun emvBooksInOrder() {
        val groups = eval("hf_visa_apple_transit_bypass").filter { it.suite == Suite.EMV }.groupBy { it.group }.values
            .map { g -> g.map { it.reference.substringAfter("EMV CL Book ").first() } }
        for (books in groups) assertEquals(books.sorted(), books)
        assertTrue(listOf('B', 'C', 'D') in groups.map { it.distinct() })
    }
}
