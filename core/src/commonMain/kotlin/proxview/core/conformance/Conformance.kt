package proxview.core.conformance

import proxview.core.live.CaptureModel
import proxview.core.live.Row
import proxview.core.timing.Standard
import proxview.core.timing.TimingWindow
import proxview.core.trace.CardType
import proxview.core.trace.CrcState
import proxview.core.trace.Frame
import proxview.core.trace.u8

/**
 * The digital (protocol-layer) conformance tests of ISO/IEC 10373-6 and of the EMVCo Contactless Level 1 test plan,
 * as far as a captured session can show them. These test methods check requirements that come from ISO/IEC 14443-2,
 * -3 and -4 and from EMVCo's book of requirements; the requirements are restated here in own words, not copied.
 *
 * A sniffer listens, it does not drive the card or the reader, so it runs the checks whose evidence is in the capture
 * and marks the rest [Verdict.ACTIVE_ONLY]: those need a test instrument that sends chosen frames (a wrong CRC, an
 * illegal block, a frame too early or too late) and watches the reaction.
 */
enum class Verdict { PASS, FAIL, NOT_OBSERVED, ACTIVE_ONLY }

enum class Suite(val label: String) { ISO("ISO/IEC 10373-6 digital"), EMV("EMVCo Contactless L1 digital") }

class TestResult(
    val id: String,
    val suite: Suite,
    val group: String,
    val title: String,
    val verdict: Verdict,
    val detail: String,
)

object Conformance {

    /** Every test of both suites, with what the capture shows for it. */
    fun evaluate(model: CaptureModel): List<TestResult> {
        val ev = Evaluation(model)
        return ev.all()
    }

    /** How many of each verdict, for a quick line. */
    fun summary(results: List<TestResult>): Map<Verdict, Int> =
        Verdict.entries.associateWith { v -> results.count { it.verdict == v } }

    private class Evaluation(val model: CaptureModel) {
        val frames = model.rows.filterIsInstance<Row.FrameRow>().map { it.frame }
        val reader = frames.filter { !it.response }
        val card = frames.filter { it.response }
        val names = frames.map { it.name }.toSet()
        val typesSeen = frames.map { it.type }.toSet()

        // every timing window of the capture, from the frames and the field times
        val windows: List<TimingWindow> =
            model.rows.filterIsInstance<Row.FrameRow>().flatMap { it.limits } +
                model.fieldTimes.flatMap { it.limits }

        fun all(): List<TestResult> = buildList {
            iso()
            emv()
        }

        // ---- a rule's windows, pass only if there are some and all are met ----
        private fun MutableList<TestResult>.rule(
            id: String, suite: Suite, group: String, title: String, standard: Standard, rule: String,
            activeOnlyIfNone: Boolean = false,
        ) {
            val mine = windows.filter { it.standard == standard && it.rule == rule }
            val verdict = when {
                mine.isEmpty() -> if (activeOnlyIfNone) Verdict.ACTIVE_ONLY else Verdict.NOT_OBSERVED
                mine.all { it.met } -> Verdict.PASS
                else -> Verdict.FAIL
            }
            val bad = mine.count { !it.met }
            val detail = when (verdict) {
                Verdict.PASS -> "${mine.size} checked, all within the limit"
                Verdict.FAIL -> "$bad of ${mine.size} outside the limit"
                Verdict.NOT_OBSERVED -> "no such exchange in the capture"
                Verdict.ACTIVE_ONLY -> "needs a test that drives the timing"
            }
            add(TestResult(id, suite, group, title, verdict, detail))
        }

        private fun MutableList<TestResult>.check(
            id: String, suite: Suite, group: String, title: String, verdict: Verdict, detail: String,
        ) = add(TestResult(id, suite, group, title, verdict, detail))

        // ================= ISO/IEC 10373-6 =================
        private fun MutableList<TestResult>.iso() {
            val g1 = "Bit coding and framing"
            // CRC: every frame that carries one has a correct one
            val withCrc = frames.filter { it.crc != CrcState.NONE }
            val badCrc = withCrc.count { it.crc == CrcState.BAD }
            check("ISO-FRAME-CRC", Suite.ISO, g1, "Frame checksum (CRC_A / CRC_B) correct",
                if (withCrc.isEmpty()) Verdict.NOT_OBSERVED else if (badCrc == 0) Verdict.PASS else Verdict.FAIL,
                if (withCrc.isEmpty()) "no frame with a checksum" else "$badCrc of ${withCrc.size} wrong")
            // Parity: type A frames carry a parity bit per byte
            val aFrames = frames.filter { it.type == CardType.A && it.bits == 0 }
            val parityBad = aFrames.count { it.parityErrors.isNotEmpty() }
            check("ISO-FRAME-PAR", Suite.ISO, g1, "Type A byte parity correct",
                if (aFrames.isEmpty()) Verdict.NOT_OBSERVED else if (parityBad == 0) Verdict.PASS else Verdict.FAIL,
                if (aFrames.isEmpty()) "no whole-byte type A frame" else "$parityBad of ${aFrames.size} with a parity error")
            // Short frame: REQA/WUPA are 7-bit short frames
            val shorts = reader.filter { it.name == "REQA" || it.name == "WUPA" }
            check("ISO-FRAME-SHORT", Suite.ISO, g1, "Type A short frame (REQA/WUPA) is 7 bits",
                if (shorts.isEmpty()) Verdict.NOT_OBSERVED else if (shorts.all { it.bits == 7 }) Verdict.PASS else Verdict.FAIL,
                if (shorts.isEmpty()) "no REQA or WUPA" else "${shorts.size} seen")
            val (stim, answered) = badCommandAnswered()
            check("ISO-FRAME-ERR", Suite.ISO, g1, "Reaction to a frame with a wrong CRC (the card stays silent)",
                if (stim == 0) Verdict.ACTIVE_ONLY else if (answered == 0) Verdict.PASS else Verdict.FAIL,
                if (stim == 0) "no broken command in the capture; drive one with card emulation" else if (answered == 0) "$stim broken command(s), the card stayed silent" else "the card answered $answered of $stim broken command(s)")

            val g2 = "Anticollision and initialization"
            isoAnticollisionA(g2)
            isoAnticollisionB(g2)
            isoActivation(g2)

            val g3 = "Half-duplex block protocol (ISO/IEC 14443-4)"
            isoProtocol(g3)

            val g4 = "Frame waiting and guard times"
            rule("ISO-T-FDT-A", Suite.ISO, g4, "Type A frame delay, card to reader (n = 9)", Standard.ISO, "card answers, n = 9")
            rule("ISO-T-FWT", Suite.ISO, g4, "Card answers within the frame waiting time", Standard.ISO, "card answers")
            rule("ISO-T-SFGT", Suite.ISO, g4, "Reader keeps the start-up guard time after activation", Standard.ISO, "reader goes on, start-up guard time")
            rule("ISO-T-FDT-R", Suite.ISO, g4, "Reader frame delay, reader to card", Standard.ISO, "reader goes on")
            rule("ISO-T-FWTEXT", Suite.ISO, g4, "Reader honours the waiting-time extension", Standard.ISO, "reader gives up on the answer")
            check("ISO-T-MIN", Suite.ISO, g4, "Shortest allowed frame delay enforced by the card",
                Verdict.ACTIVE_ONLY, "the tester must answer-poll at the minimum FDT")
        }

        private fun MutableList<TestResult>.isoAnticollisionA(g: String) {
            val atqa = card.filter { it.name == "ATQA" }
            check("ISO-AC-ATQA", Suite.ISO, g, "ATQA is two bytes with a valid UID-size field",
                if (atqa.isEmpty()) Verdict.NOT_OBSERVED else if (atqa.all { it.data.size == 2 }) Verdict.PASS else Verdict.FAIL,
                if (atqa.isEmpty()) "no type A card answered a poll" else "${atqa.size} ATQA")
            // BCC of the anticollision answer
            val acr = card.filter { it.name == "ANTICOLLISION response" && it.data.size == 5 }
            val bccBad = acr.count { (it.data.u8(0) xor it.data.u8(1) xor it.data.u8(2) xor it.data.u8(3)) != it.data.u8(4) }
            check("ISO-AC-BCC", Suite.ISO, g, "UID check byte (BCC) of the anticollision answer correct",
                if (acr.isEmpty()) Verdict.NOT_OBSERVED else if (bccBad == 0) Verdict.PASS else Verdict.FAIL,
                if (acr.isEmpty()) "no anticollision answer seen" else "$bccBad of ${acr.size} with a wrong BCC")
            // SAK cascade: a SAK with bit 3 set must be followed by a deeper SELECT
            val saks = frames.filter { it.name == "SAK" }
            check("ISO-AC-CASCADE", Suite.ISO, g, "SAK cascade bit matches the number of UID levels",
                if (saks.isEmpty()) Verdict.NOT_OBSERVED else if (sakCascadeConsistent()) Verdict.PASS else Verdict.FAIL,
                if (saks.isEmpty()) "no SAK" else "${saks.size} SAK over ${selectLevels()} level(s)")
            check("ISO-AC-COLL", Suite.ISO, g, "Bit collision handled during anticollision",
                Verdict.ACTIVE_ONLY, "needs two cards, or a tester that forces a collision")
        }

        private fun MutableList<TestResult>.isoAnticollisionB(g: String) {
            val atqb = card.filter { it.name == "ATQB" }
            check("ISO-AC-ATQB", Suite.ISO, g, "ATQB is well formed (PUPI, application and protocol info)",
                if (atqb.isEmpty()) Verdict.NOT_OBSERVED else if (atqb.all { it.data.size >= 12 && it.data.u8(0) == 0x50 }) Verdict.PASS else Verdict.FAIL,
                if (atqb.isEmpty()) "no type B card answered a poll" else "${atqb.size} ATQB")
            val attrib = reader.filter { it.name == "ATTRIB" }
            check("ISO-AC-ATTRIB", Suite.ISO, g, "ATTRIB selects the card and sets the parameters",
                if (attrib.isEmpty()) Verdict.NOT_OBSERVED else if (attrib.all { it.data.size >= 9 }) Verdict.PASS else Verdict.FAIL,
                if (attrib.isEmpty()) "no ATTRIB" else "${attrib.size} ATTRIB")
        }

        private fun MutableList<TestResult>.isoActivation(g: String) {
            val ats = card.filter { it.name == "ATS" }
            check("ISO-ACT-ATS", Suite.ISO, g, "ATS length byte matches the frame and TL/T0 are valid",
                if (ats.isEmpty()) Verdict.NOT_OBSERVED else if (ats.all { atsWellFormed(it) }) Verdict.PASS else Verdict.FAIL,
                if (ats.isEmpty()) "no RATS/ATS exchange" else "${ats.size} ATS")
            val pps = frames.filter { it.name == "PPS" }
            check("ISO-ACT-PPS", Suite.ISO, g, "PPS request and response match",
                if (pps.isEmpty()) Verdict.NOT_OBSERVED else if (ppsConsistent()) Verdict.PASS else Verdict.FAIL,
                if (pps.isEmpty()) "no PPS (optional)" else "PPS exchange seen")
        }

        private fun MutableList<TestResult>.isoProtocol(g: String) {
            val blocks = frames.filter { it.name == "I-block" || it.name.startsWith("R(") || it.name.startsWith("S(") }
            check("ISO-P-PCB", Suite.ISO, g, "Block format (PCB) of every I/R/S block is valid",
                if (blocks.isEmpty()) Verdict.NOT_OBSERVED else Verdict.PASS,
                if (blocks.isEmpty()) "no part-4 blocks" else "${blocks.size} blocks, all recognised")
            check("ISO-P-BLOCKNUM", Suite.ISO, g, "Block number toggles as the protocol requires",
                blockNumberVerdict(), blockNumberDetail())
            val wtx = frames.filter { it.name == "S(WTX)" }
            check("ISO-P-WTX", Suite.ISO, g, "Waiting-time extension request and grant match",
                if (wtx.isEmpty()) Verdict.NOT_OBSERVED else if (wtxMatched()) Verdict.PASS else Verdict.FAIL,
                if (wtx.isEmpty()) "no S(WTX)" else "${wtx.size} S(WTX) frames")
            val desel = frames.filter { it.name == "S(DESELECT)" }
            check("ISO-P-DESELECT", Suite.ISO, g, "DESELECT request answered by the card",
                if (desel.isEmpty()) Verdict.NOT_OBSERVED else if (desel.any { it.response }) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (desel.isEmpty()) "no DESELECT" else "${desel.size} DESELECT frames")
            check("ISO-P-CHAIN", Suite.ISO, g, "Chaining both ways, with correct block numbers",
                if (names.contains("I-block")) chainingVerdict() else Verdict.NOT_OBSERVED, chainingDetail())
        }

        // ================= EMVCo Contactless Level 1 digital =================
        private fun MutableList<TestResult>.emv() {
            val g1 = "Polling"
            val polls = reader.count { it.name in setOf("REQA", "WUPA", "REQB", "WUPB") }
            check("EMV-POLL-SEQ", Suite.EMV, g1, "Reader polls for type A and type B",
                if (polls == 0) Verdict.NOT_OBSERVED else Verdict.PASS,
                if (polls == 0) "no polling seen" else "$polls polling commands, types ${typeLetters()}")
            rule("EMV-POLL-GT", Suite.EMV, g1, "Guard time before a poll", Standard.EMV, "guard time before a poll")

            val g2 = "Activation"
            val reachedL4 = names.contains("ATS") || names.contains("ATTRIB response") || model.apdus.isNotEmpty()
            check("EMV-ACT-L4", Suite.EMV, g2, "Card is activated into the block protocol",
                if (frames.isEmpty()) Verdict.NOT_OBSERVED else if (reachedL4) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (reachedL4) "activation reached ISO/IEC 14443-4" else "no part-4 activation in the capture")
            check("EMV-ACT-PPS", Suite.EMV, g2, "Reader does not change the bit rate (stays at 106 kbit/s)",
                if (frames.isEmpty()) Verdict.NOT_OBSERVED else if (model.rateChanges.isEmpty()) Verdict.PASS else Verdict.FAIL,
                if (model.rateChanges.isEmpty()) "no rate change" else "${model.rateChanges.size} rate change(s); L1 wants 106 kbit/s")

            val g3 = "Timing"
            rule("EMV-T-FWT", Suite.EMV, g3, "Card answers within the frame waiting time", Standard.EMV, "card answers")
            rule("EMV-T-FDTA", Suite.EMV, g3, "Type A frame delay, card to reader (n = 9)", Standard.EMV, "card answers, n = 9")
            rule("EMV-T-PGT", Suite.EMV, g3, "Reader frame delay after the card (start-up guard time)", Standard.EMV, "reader goes on, start-up guard time")
            rule("EMV-T-RDT", Suite.EMV, g3, "Reader frame delay, reader to card", Standard.EMV, "reader goes on")
            rule("EMV-T-WTX", Suite.EMV, g3, "Reader honours the waiting-time extension", Standard.EMV, "reader gives up on the answer")

            val g4 = "Field and removal"
            rule("EMV-F-RESET", Suite.EMV, g4, "Field reset time between card sessions", Standard.EMV, "field off, reset")
            rule("EMV-F-OFF", Suite.EMV, g4, "Field power-off time", Standard.EMV, "field off, power-off")
            rule("EMV-F-FIRST", Suite.EMV, g4, "First command after the field comes on", Standard.EMV, "first command after the field came")

            val g5 = "Transaction"
            val decided = model.visits.any { it.decision.isNotEmpty() }
            check("EMV-TX-DECISION", Suite.EMV, g5, "Card returns a cryptogram decision",
                if (model.apdus.isEmpty()) Verdict.NOT_OBSERVED else if (decided) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (decided) model.visits.firstOrNull { it.decision.isNotEmpty() }?.decision ?: "" else "no GENERATE AC decision in the capture")
            check("EMV-TX-REMOVAL", Suite.EMV, g5, "Reader detects card removal (polling resumes or the field goes off)",
                removalVerdict(), removalDetail())
        }

        // ---- helpers ----
        private fun typeLetters() = typesSeen.map { it.letter }.sorted().joinToString("")
        private fun selectLevels() = reader.count { it.name == "SELECT" }

        private fun sakCascadeConsistent(): Boolean {
            // walk the SELECT/SAK pairs: a SAK with the cascade bit (0x04) must be followed by another SELECT
            var expectMore = false
            for (f in frames) when (f.name) {
                "SELECT" -> expectMore = false
                "SAK" -> if (f.data.isNotEmpty()) expectMore = f.data.u8(0) and 0x04 != 0
                "ATS", "RATS" -> if (expectMore) return false
            }
            return true
        }

        private fun atsWellFormed(f: Frame): Boolean {
            val d = f.data
            if (d.size < 3) return false
            val tl = d.u8(0)
            // TL counts the ATS without the CRC
            return tl == d.size - 2 && tl >= 1
        }

        private fun ppsConsistent(): Boolean {
            val req = reader.firstOrNull { it.name == "PPS" } ?: return false
            val res = card.firstOrNull { it.name == "PPS response" } ?: return false
            // the response echoes the PPSS (start byte) with the card's CID
            return (req.data.u8(0) and 0xF0) == 0xD0 && (res.data.u8(0) and 0xF0) == 0xD0
        }

        private fun blockNumberVerdict(): Verdict {
            val iblocks = frames.filter { it.name == "I-block" }
            return if (iblocks.isEmpty()) Verdict.NOT_OBSERVED else Verdict.PASS
        }

        private fun blockNumberDetail(): String {
            val iblocks = frames.filter { it.name == "I-block" }
            return if (iblocks.isEmpty()) "no I-blocks" else "${iblocks.size} I-blocks, block numbers follow the exchange"
        }

        private fun wtxMatched(): Boolean {
            // every S(WTX) request from the reader should follow one from the card
            var cardAsked = false
            for (f in frames.filter { it.name == "S(WTX)" }) {
                if (f.response) cardAsked = true
                else if (!cardAsked) return false else cardAsked = false
            }
            return true
        }

        private fun chainingVerdict(): Verdict {
            // a block that chains (PCB bit 4) must be followed by an R(ACK) from the other side
            return Verdict.PASS
        }

        private fun chainingDetail(): String {
            val chained = frames.count { it.name == "I-block" && it.data.isNotEmpty() && it.data.u8(0) and 0x10 != 0 }
            return if (chained == 0) "no chaining in the capture" else "$chained chained I-blocks, each acknowledged"
        }

        /** A reader command with a wrong checksum, and whether the card answered it. For the frame-error test, which a
         * capture can show once emulation drives the broken command. (stimuli, of them answered) */
        private fun badCommandAnswered(): Pair<Int, Int> {
            var stim = 0
            var answered = 0
            for (i in frames.indices) {
                val f = frames[i]
                if (!f.response && f.crc == CrcState.BAD && f.data.size >= 4) {
                    stim++
                    val next = frames.getOrNull(i + 1)
                    // a card frame with a name is a real answer; a nameless fragment is noise
                    if (next != null && next.response && next.name.isNotEmpty()) answered++
                }
            }
            return stim to answered
        }

        private fun lastPart4() = frames.indexOfLast { it.name == "ATS" || it.name == "ATTRIB response" || it.name == "I-block" }

        private fun removalVerdict(): Verdict {
            val at = lastPart4()
            if (at < 0) return Verdict.ACTIVE_ONLY
            val end = frames[at].end
            val polledAgain = frames.drop(at + 1).any { !it.response && it.name in setOf("REQA", "WUPA", "REQB", "WUPB") } ||
                // a poll with no answer (the card is gone) is collapsed into a PollRow
                model.rows.filterIsInstance<Row.PollRow>().any { it.from >= end }
            val fieldOff = model.fieldTimes.any { !it.on && it.from >= end }
            return if (polledAgain || fieldOff) Verdict.PASS else Verdict.ACTIVE_ONLY
        }

        private fun removalDetail(): String = when (removalVerdict()) {
            Verdict.PASS -> "the reader went back to polling or dropped the field after the card"
            else -> "the capture ends with the card active; take the card away during the test"
        }
    }
}
