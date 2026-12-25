package proxview.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue
import proxview.core.conformance.Conformance
import proxview.core.live.CaptureModel

/** The conformance evaluator must never throw, however damaged the trace. */
class ConformanceFuzzTest {
    private val names = listOf(
        "hf_mfdes_sniff", "hf_visa_apple_transit_bypass", "hf_mfp_mad_sl3", "hf_14b_cryptorf_select",
        "hf_seos_sniff_fc54_cn64001", "hf_14b_xerox_info", "hf_14a_ictel_info", "hf_iclass_sniff",
    )

    @Test
    fun neverThrowsOnDamagedTraces() {
        val r = Random(42)
        var runs = 0
        for (name in names) {
            val base = resource("recorded/$name.trace")
            repeat(250) {
                val d = base.copyOf()
                // flip some bytes, and truncate at a random point
                repeat(r.nextInt(1, 30)) { d[r.nextInt(d.size)] = r.nextInt(256).toByte() }
                val cut = d.copyOf(r.nextInt(1, d.size))
                val m = CaptureModel()
                // feed in random-sized chunks, like a live stream
                var p = 0
                while (p < cut.size) {
                    val n = r.nextInt(1, 200)
                    m.add(cut.copyOfRange(p, minOf(cut.size, p + n)))
                    p += n
                }
                m.finish()
                val results = Conformance.evaluate(m)
                // every result is well-formed
                assertTrue(results.all { it.title.isNotEmpty() && it.detail.isNotEmpty() })
                runs++
            }
        }
        assertTrue(runs >= 2000)
    }
}
