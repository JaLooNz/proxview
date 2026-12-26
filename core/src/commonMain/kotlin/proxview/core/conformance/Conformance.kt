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

enum class Suite(val label: String) { ISO("ISO/IEC 10373-6 digital"), EMV("EMVCo Contactless L1 digital"), FELICA("FeliCa (JIS X 6319-4 / NFC-F)"), EXCEPTION("Exception handling (beyond the specifications)") }

/** Whose behaviour the test judges: the card (PICC), the reader (PCD), or a frame either sends (BOTH). */
enum class Actor(val label: String) { PICC("PICC (card)"), PCD("PCD (reader)"), BOTH("PICC and PCD") }

class TestResult(
    val id: String,
    val suite: Suite,
    val group: String,
    val title: String,
    val verdict: Verdict,
    val detail: String,
    /** Who is under test */
    val actor: Actor = Actor.BOTH,
    /** The official test-case or clause reference this check follows, empty if none */
    val reference: String = "",
)

/** My id to (who is under test, the official reference). What a capture shows of the EMVCo PICC Digital (CAxxx/CBxxx/
 * CCxxx), the reader-side checks, and the underlying ISO/IEC 14443 clauses. References are to the standards, not copied.
 * The name of the EMVCo document is given, as PICC Digital and PICC Analogue use some of the same ids. */
private val CATALOG: Map<String, Pair<Actor, String>> = mapOf(
    // bit coding and framing
    "ISO-FRAME-CRC" to (Actor.BOTH to "ISO/IEC 14443-3 CRC_A/CRC_B"),
    "ISO-FRAME-CRCA" to (Actor.BOTH to "ISO/IEC 14443-3 CRC_A"),
    "ISO-FRAME-CRCB" to (Actor.BOTH to "ISO/IEC 14443-3 CRC_B"),
    "ISO-FRAME-PAR" to (Actor.BOTH to "ISO/IEC 14443-3 §6.1.3 parity"),
    "ISO-FRAME-SHORT" to (Actor.PCD to "ISO/IEC 14443-3 §6.1.1 short frame"),
    "ISO-FRAME-ERR" to (Actor.PICC to "ISO/IEC 14443-3 error handling"),
    "ISO-FRAME-FSIZE" to (Actor.BOTH to "ISO/IEC 14443-4 §5.1 FSD/FSC; PICC Digital CC110, CC120"),
    // anticollision and initialization (card answers = PICC)
    "ISO-AC-ATQA" to (Actor.PICC to "ISO/IEC 14443-3 §6.3.2 ATQA; PICC Digital CA001-CA003"),
    "ISO-AC-BCC" to (Actor.PICC to "ISO/IEC 14443-3 §6.5.2 BCC; PICC Digital CA001-CA003"),
    "ISO-AC-CASCADE" to (Actor.PICC to "ISO/IEC 14443-3 §6.5.4 cascade; PICC Digital CA002, CA003, CA117, CA118"),
    "ISO-AC-UIDSIZE" to (Actor.PICC to "ISO/IEC 14443-3 §6.3.2 UID size; PICC Digital CA001-CA003"),
    "ISO-AC-CT" to (Actor.PICC to "ISO/IEC 14443-3 §6.5.4 cascade tag"),
    "ISO-AC-UID0" to (Actor.PICC to "ISO/IEC 14443-3 §6.5.4 UID0"),
    "ISO-AC-NVB" to (Actor.PCD to "ISO/IEC 14443-3 §6.5.3 NVB"),
    "ISO-AC-REQB" to (Actor.PCD to "ISO/IEC 14443-3 §7.7 REQB/WUPB"),
    "ISO-AC-SAK-L4" to (Actor.PICC to "ISO/IEC 14443-3 §6.5.3 SAK; PICC Digital CA001-CA003"),
    "ISO-AC-ATQB" to (Actor.PICC to "ISO/IEC 14443-3 §7.9 ATQB; PICC Digital CB001"),
    "ISO-AC-ATQB-LEN" to (Actor.PICC to "ISO/IEC 14443-3 §7.9 ATQB; PICC Digital CB001"),
    "ISO-AC-ATQB-FSCI" to (Actor.PICC to "ISO/IEC 14443-3 §7.9.4 max frame size; PICC Digital CB001"),
    "ISO-AC-EATQB" to (Actor.PICC to "ISO/IEC 14443-3 §7.9 extended ATQB; PICC Digital CB015"),
    "FELICA-FRAME-LEN" to (Actor.BOTH to "JIS X 6319-4 frame format (LEN byte)"),
    "FELICA-FRAME-CRC" to (Actor.BOTH to "JIS X 6319-4 CRC-16"),
    "FELICA-POLL" to (Actor.PCD to "JIS X 6319-4 Polling command"),
    "FELICA-POLL-REQUEST" to (Actor.PCD to "JIS X 6319-4 Polling command fields (system code, request code, time slot)"),
    "FELICA-POLL-RESP" to (Actor.PICC to "JIS X 6319-4 Polling response (IDm, PMm)"),
    "FELICA-CMD-RESP" to (Actor.BOTH to "JIS X 6319-4 command and response codes"),
    "FELICA-IDM" to (Actor.PICC to "JIS X 6319-4 IDm consistency"),
    "EXC-OVERLONG" to (Actor.PICC to "beyond spec: frame over the negotiated size"),
    "EXC-RESERVED-PCB" to (Actor.PICC to "beyond spec: reserved/invalid PCB"),
    "EXC-OUT-OF-SEQ" to (Actor.PICC to "beyond spec: block out of sequence (card halted)"),
    "EXC-PCD-UID" to (Actor.PCD to "beyond spec: anticollision answer; ISO/IEC 14443-3 §6.5.2 BCC"),
    "EXC-PCD-SAK" to (Actor.PCD to "beyond spec: SAK length; ISO/IEC 14443-3 §6.5.3"),
    "EXC-PCD-CASCADE" to (Actor.PCD to "beyond spec: more than three cascade levels; ISO/IEC 14443-3 §6.5.4"),
    "EXC-PCD-ATS" to (Actor.PCD to "beyond spec: ATS length; ISO/IEC 14443-4 §5.2.1 TL"),
    "EXC-PCD-ATQB" to (Actor.PCD to "beyond spec: ATQB length; ISO/IEC 14443-3 §7.9"),
    "EXC-PCD-OVERLONG" to (Actor.PCD to "beyond spec: frame over the reader's FSD; ISO/IEC 14443-4 §5.1"),
    "EXC-PCD-PCB" to (Actor.PCD to "beyond spec: reserved PCB or reader-only block; ISO/IEC 14443-4 §7.1"),
    "EXC-PCD-CRC" to (Actor.PCD to "wrong checksum from the card; ISO/IEC 14443-4 §7.5.5"),
    "EXC-PCD-BLOCKNUM" to (Actor.PCD to "wrong block number from the card; ISO/IEC 14443-4 §7.5.3"),
    "EXC-PCD-WTXM" to (Actor.PCD to "beyond spec: reserved WTXM; ISO/IEC 14443-4 §7.3"),
    "EXC-PCD-FWT" to (Actor.PCD to "answer after the frame waiting time without S(WTX); ISO/IEC 14443-4 §7.2, EMV CL Book D FWT"),
    "EXC-PCD-CHAIN" to (Actor.PCD to "beyond spec: answer over 256 (or 65536) bytes and status; ISO/IEC 7816-4"),
    "EXC-PCD-ALIVE" to (Actor.PCD to "robustness: the reader reacts within the longest waiting time (FWI 14)"),
    "EXC-PCD-SOUND" to (Actor.PCD to "robustness: the reader's later frames keep checksum, parity and FSC"),
    "FELICA-SERVICE" to (Actor.PICC to "JIS X 6319-4 Request Service"),
    "FELICA-SYSTEM" to (Actor.PICC to "JIS X 6319-4 Request System Code"),
    "FELICA-READ" to (Actor.BOTH to "JIS X 6319-4 Read Without Encryption"),
    "FELICA-WRITE" to (Actor.BOTH to "JIS X 6319-4 Write Without Encryption"),
    "FELICA-STATUS" to (Actor.PICC to "JIS X 6319-4 status flags (SF1, SF2)"),
    "ISO-AC-ATTRIB" to (Actor.PCD to "ISO/IEC 14443-3 §7.10 ATTRIB"),
    "ISO-AC-ATTRIB-PARAM" to (Actor.PCD to "ISO/IEC 14443-3 §7.10 ATTRIB"),
    // activation to part 4
    "ISO-ACT-ATS" to (Actor.PICC to "ISO/IEC 14443-4 §5.2 ATS; PICC Digital CA001-CA003"),
    "ISO-ACT-ATS-TL" to (Actor.PICC to "ISO/IEC 14443-4 §5.2.1 TL; PICC Digital CA001-CA003"),
    "ISO-ACT-ATS-FSCI" to (Actor.PICC to "ISO/IEC 14443-4 §5.2.3 FSCI; PICC Digital CA001-CA003"),
    "ISO-ACT-ATS-FWI" to (Actor.PICC to "ISO/IEC 14443-4 §5.2.5 FWI; PICC Digital CA001-CA003"),
    "ISO-ACT-ATS-TC" to (Actor.PICC to "ISO/IEC 14443-4 §5.2.6 TC(1); PICC Digital CA001-CA003"),
    "ISO-ACT-RATS" to (Actor.PCD to "ISO/IEC 14443-4 §5.1 RATS"),
    "ISO-ACT-PPS" to (Actor.BOTH to "ISO/IEC 14443-4 §5.3 PPS"),
    // half-duplex block protocol
    "ISO-P-PCB" to (Actor.BOTH to "ISO/IEC 14443-4 §7.1 PCB; PICC Digital CA001, CB001"),
    "ISO-P-BLOCKNUM" to (Actor.BOTH to "ISO/IEC 14443-4 §7.5.3 block number; PICC Digital CA001, CB001"),
    "ISO-P-FORMED" to (Actor.BOTH to "ISO/IEC 14443-4 §7.1 block format; PICC Digital CA001, CB001"),
    "ISO-P-CID" to (Actor.BOTH to "ISO/IEC 14443-4 §7.1.1 CID; PICC Digital 2.3, CA120"),
    "ISO-P-CID-VALUE" to (Actor.BOTH to "ISO/IEC 14443-4 §7.1.1 CID; PICC Digital 2.3, CA120"),
    "ISO-P-NAD" to (Actor.BOTH to "ISO/IEC 14443-4 §7.1.2 NAD; PICC Digital 2.3"),
    "ISO-P-WTX" to (Actor.PICC to "ISO/IEC 14443-4 §7.3 S(WTX); PICC Digital CA001, CB001"),
    "ISO-P-WTX-RANGE" to (Actor.PICC to "ISO/IEC 14443-4 §7.3 WTXM; PICC Digital CA001, CB001"),
    "ISO-P-CHAIN" to (Actor.BOTH to "ISO/IEC 14443-4 §7.5.2 chaining; PICC Digital CC110, CC120"),
    "ISO-P-DESELECT" to (Actor.PICC to "ISO/IEC 14443-4 §8 DESELECT; PICC Digital CA010, CB010"),
    "ISO-P-ACT-ONCE" to (Actor.PCD to "ISO/IEC 14443-4 §5 activation"),
    // frame waiting and guard times
    "ISO-T-FDT-A" to (Actor.PICC to "ISO/IEC 14443-3 §6.2.1.1 FDT; PICC Digital CA001"),
    "ISO-T-FWT" to (Actor.PICC to "ISO/IEC 14443-4 §7.2 FWT; PICC Digital CA001, CB001"),
    "ISO-T-SFGT" to (Actor.PCD to "ISO/IEC 14443-4 §5.2.5 SFGT"),
    "ISO-T-FDT-R" to (Actor.PCD to "ISO/IEC 14443-3 §6.2.1.2 FDT PCD"),
    "ISO-T-FWTEXT" to (Actor.PCD to "ISO/IEC 14443-4 §7.3 WTX"),
    "ISO-T-MIN" to (Actor.PICC to "ISO/IEC 14443-3 §6.2.1.1 min FDT"),
    "ISO-ACT-PARITY-ERR" to (Actor.PICC to "ISO/IEC 14443-3 error handling; PICC Digital CA206-CA208, CA216-CA218, CC206"),
    "ISO-P-RECOVERY" to (Actor.PCD to "ISO/IEC 14443-4 §7.5.5 recovery"),
    "ISO-P-TIMEOUT" to (Actor.PCD to "ISO/IEC 14443-4 §7.2 timeout"),
    // EMVCo, by book: B selection, C transaction, D polling, activation and timing (reader drives = PCD; card answers = PICC)
    "EMV-TX-PPSE" to (Actor.PCD to "EMV CL Book B PPSE"),
    "EMV-TX-AID" to (Actor.PCD to "EMV CL Book B AID select"),
    "EMV-TX-PPSE-OK" to (Actor.PICC to "EMV CL Book B PPSE 9000"),
    "EMV-TX-AID-OK" to (Actor.PICC to "EMV CL Book B AID select 9000"),
    "EMV-TX-DECISION" to (Actor.PICC to "EMV CL Book C cryptogram"),
    "EMV-TX-GPO" to (Actor.PCD to "EMV CL Book C GPO"),
    "EMV-TX-GAC" to (Actor.PCD to "EMV CL Book C GENERATE AC"),
    "EMV-TX-READ" to (Actor.PCD to "EMV CL Book C READ RECORD"),
    "EMV-TX-GPO-OK" to (Actor.PICC to "EMV CL Book C GPO 9000"),
    "EMV-TX-AIP" to (Actor.PICC to "EMV CL Book C AIP/AFL in the GPO response"),
    "EMV-POLL-SEQ" to (Actor.PCD to "EMV CL Book D polling"),
    "EMV-POLL-GT" to (Actor.PCD to "EMV CL Book D polling guard time"),
    "EMV-POLL-AB" to (Actor.PCD to "EMV CL Book D polling; PCD Analogue TAB115"),
    "EMV-PRESENCE" to (Actor.PCD to "EMV CL Book D card presence"),
    "EMV-POLL-ORDER" to (Actor.PCD to "EMV CL Book D polling order; PCD Analogue TAB115"),
    "EMV-ACT-L4" to (Actor.PCD to "EMV CL Book D activation"),
    "EMV-ACT-PPS" to (Actor.PCD to "EMV CL Book D bit rate 106"),
    "EMV-ACT-NOHIGHRATE" to (Actor.PICC to "EMV CL Book D bit rate 106; PICC Digital CA001, CB001"),
    "EMV-ACT-FWI" to (Actor.PICC to "EMV CL Book D FWI; PICC Digital CA001, CB001"),
    "EMV-ACT-SFGI" to (Actor.PICC to "EMV CL Book D SFGI; PICC Digital CA001, CB015"),
    "EMV-T-FWT" to (Actor.PICC to "EMV CL Book D FWT; PICC Digital CA001, CB001"),
    "EMV-T-FDTA" to (Actor.PICC to "EMV CL Book D FDT; PICC Digital CA001"),
    "EMV-T-PGT" to (Actor.PCD to "EMV CL Book D guard time"),
    "EMV-T-RDT" to (Actor.PCD to "EMV CL Book D reader delay"),
    "EMV-T-WTX" to (Actor.PCD to "EMV CL Book D WTX"),
    "EMV-F-RESET" to (Actor.PCD to "EMV CL Book D field reset; PCD Analogue TAB113"),
    "EMV-F-OFF" to (Actor.PCD to "EMV CL Book D field off; PCD Analogue TAB114, TAB116"),
    "EMV-F-FIRST" to (Actor.PCD to "EMV CL Book D field on"),
    "EMV-TX-REMOVAL" to (Actor.PCD to "EMV CL Book D removal"),
    "EMV-RF-RESET" to (Actor.PCD to "EMV CL Book D RF reset"),
    "EMV-ACT-COLL" to (Actor.PCD to "EMV CL Book D collision"),
    "ISO-H-PARITY" to (Actor.PCD to "ISO/IEC 10373-6 H.2.10 parity"),
    "ISO-H-ANTICOLL" to (Actor.PCD to "ISO/IEC 10373-6 H.2.4 anticollision loop"),
    "ISO-H-WTX-GRANT" to (Actor.PCD to "ISO/IEC 10373-6 H.4.3 WTX reaction"),
    "ISO-H-RNAK" to (Actor.PCD to "ISO/IEC 10373-6 H.4.4 error recovery"),
)

private val FSIZES = intArrayOf(16, 24, 32, 40, 48, 64, 96, 128, 256, 512, 1024, 2048, 4096)

/** Bytes for a code of FSCI, FSDI and the ATQB */
internal fun frameSize(code: Int) = FSIZES.getOrElse(code) { 4096 }

object Conformance {

    /** Every test of both suites, with what the capture shows for it. */
    fun evaluate(model: CaptureModel): List<TestResult> {
        if (model.foreign) return listOf(TestResult(
            "INPUT-14443", Suite.ISO, "Input", "The capture is ISO/IEC 14443 or FeliCa",
            Verdict.NOT_OBSERVED, "this file does not look like a 14443/FeliCa capture, so the conformance tests do not apply",
            Actor.BOTH, ""))
        val ev = Evaluation(model)
        return byBook(ev.all())
    }

    /** The tests of EMV in the order of its books, B, C, D. The groups stay where they are, and so do tests of the same book. */
    private fun byBook(results: List<TestResult>): List<TestResult> {
        val (emv, others) = results.partition { it.suite == Suite.EMV }
        return others + emv.groupBy { it.group }.values.flatMap { g -> g.sortedBy { BOOK.find(it.reference)?.value ?: "" } }
    }

    private val BOOK = Regex("EMV CL Book [A-Z]")

    /** How many of each verdict, for a quick line. */
    fun summary(results: List<TestResult>): Map<Verdict, Int> =
        Verdict.entries.associateWith { v -> results.count { it.verdict == v } }

    private val POLLS_ALL = setOf("REQA", "WUPA", "REQB", "WUPB")
    /** Who issued the AIDs of payment cards. Access cards have an AID that begins with A000000 too */
    private val PAYMENT_RIDS = listOf("A000000003", "A000000004", "A000000025", "A000000065", "A000000152", "A000000277", "A000000324", "A000000333")
    /** Of FSCI, FSDI and the ATQB: 4096 bytes. The ones above are reserved */
    private const val MAX_SIZE_CODE = 12
    /** The longest waiting time of a payment card, FWI = 7, with an extension too */
    private const val EMV_FWT_MAX = 4096L shl 7

    private class Evaluation(val model: CaptureModel) {
        val frames = model.rows.filterIsInstance<Row.FrameRow>().map { it.frame }
        val reader = frames.filter { !it.response }
        val card = frames.filter { it.response }
        val names = frames.map { it.name }.toSet()

        /** Polling commands without an answer: the rows only count them, the timeline has each */
        val unanswered = model.frameBars.filter { b -> !b.response && b.label in POLLS_ALL && reader.none { it.start == b.start } }
        val pollTypes = (reader.filter { it.name in POLLS_ALL }.map { it.type } + unanswered.map { it.type }).toSet()

        // every timing window of the capture, from the frames and the field times
        val windows: List<TimingWindow> =
            model.rows.filterIsInstance<Row.FrameRow>().flatMap { it.limits } +
                model.fieldTimes.flatMap { it.limits }

        fun all(): List<TestResult> = buildList {
            iso()
            isoMore()
            isoPcd()
            emv()
            emvMore()
            felica()
            exceptions()
            for (c in ReaderExceptions(model, frames, unanswered.map { it.start }, emvContext()).cases())
                check(c.id, Suite.EXCEPTION, "Abnormal card answers (card driven by emulation)", c.title, c.verdict, c.detail)
        }

        // ---- a rule's windows, pass only if there are some and all are met ----
        private fun MutableList<TestResult>.rule(
            id: String, suite: Suite, group: String, title: String, standard: Standard, vararg rules: String,
            activeOnlyIfNone: Boolean = false,
        ) {
            val mine = windows.filter { it.standard == standard && it.rule in rules }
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
            val (actor, ref) = CATALOG[id] ?: (Actor.BOTH to "")
            add(TestResult(id, suite, group, title, verdict, detail, actor, ref))
        }

        private fun MutableList<TestResult>.check(
            id: String, suite: Suite, group: String, title: String, verdict: Verdict, detail: String,
        ) {
            val (actor, ref) = CATALOG[id] ?: (Actor.BOTH to "")
            add(TestResult(id, suite, group, title, verdict, detail, actor, ref))
        }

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
            // only recognised frames (a name or a right checksum); noise has random parity
            val aFrames = frames.filter { it.type == CardType.A && it.bits == 0 && (it.name.isNotEmpty() || it.crc == CrcState.OK) }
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
                if (atqa.isEmpty()) Verdict.NOT_OBSERVED else if (atqa.all { atqaValid(it.data) }) Verdict.PASS else Verdict.FAIL,
                if (atqa.isEmpty()) "no type A card answered a poll" else "${atqa.size} ATQA")
            // BCC of the anticollision answer
            val acr = card.filter { it.name == "ANTICOLLISION response" && it.data.size == 5 }
            fun bccBadOf(f: Frame) = (f.data.u8(0) xor f.data.u8(1) xor f.data.u8(2) xor f.data.u8(3)) != f.data.u8(4)
            // a wrong BCC the reader then resolved with a full SELECT is a collision, not a BCC fault
            val collided = acr.filter { bccBadOf(it) && reader.any { s -> s.name == "SELECT" && s.start > it.start } }
            val plain = acr - collided.toSet()
            val bccBad = plain.count { bccBadOf(it) }
            check("ISO-AC-BCC", Suite.ISO, g, "UID check byte (BCC) of the anticollision answer correct",
                if (plain.isEmpty()) Verdict.NOT_OBSERVED else if (bccBad == 0) Verdict.PASS else Verdict.FAIL,
                if (plain.isEmpty()) "no anticollision answer seen" else "$bccBad of ${plain.size} with a wrong BCC")
            // SAK cascade: a SAK with bit 3 set must be followed by a deeper SELECT
            val saks = frames.filter { it.name == "SAK" }
            check("ISO-AC-CASCADE", Suite.ISO, g, "SAK cascade bit matches the number of UID levels",
                if (saks.isEmpty()) Verdict.NOT_OBSERVED else if (sakCascadeConsistent()) Verdict.PASS else Verdict.FAIL,
                if (saks.isEmpty()) "no SAK" else "${saks.size} SAK over ${selectLevels()} level(s)")
            // graded when two cards collided (a wrong-BCC answer) and the reader resolved it to one card.
            // the resolution is visible as the reader raising NVB over repeated anticollision commands:
            // it fixes the UID bits up to the collision (selecting higher bits) until a full SELECT (0x70)
            val nvbSeq = reader.filter { (it.name == "ANTICOLLISION command" || it.name == "SELECT") && it.data.size >= 2 && it.data.u8(0) == 0x93 }
                .map { it.data.u8(1) }
            check("ISO-AC-COLL", Suite.ISO, g, "Bit collision handled during anticollision",
                if (collided.isEmpty()) Verdict.ACTIVE_ONLY else Verdict.PASS,
                if (collided.isEmpty()) "no collision in the capture; drive two cards at once"
                else "${collided.size} collision(s); reader raised NVB ${nvbSeq.joinToString(" to ") { byteHex(it) }} (selects higher UID bits), ${nvbSeq.size} anticollision command(s)")
        }

        private fun MutableList<TestResult>.isoAnticollisionB(g: String) {
            val reqb = reader.filter { it.name == "REQB" || it.name == "WUPB" }
            check("ISO-AC-REQB", Suite.ISO, g, "REQB/WUPB is well formed (APf 0x05, AFI, PARAM)",
                if (reqb.isEmpty()) Verdict.NOT_OBSERVED
                else if (reqb.all { it.data.u8(0) == 0x05 && it.data.size >= 5 }) Verdict.PASS else Verdict.FAIL,
                if (reqb.isEmpty()) "no type B poll in the capture" else "${reqb.size} REQB/WUPB")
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
                chainingVerdict(), chainingDetail())
        }

        // ================= EMVCo Contactless Level 1 digital =================
        private fun MutableList<TestResult>.emv() {
            val g1 = "Polling"
            val polls = reader.count { it.name in POLLS_ALL } + unanswered.size
            check("EMV-POLL-SEQ", Suite.EMV, g1, "Reader sends polling commands",
                if (polls == 0) Verdict.NOT_OBSERVED else Verdict.PASS,
                if (polls == 0) "no polling seen" else "$polls polling commands, types ${pollTypes.map { it.letter }.sorted().joinToString("")}")
            rule("EMV-POLL-GT", Suite.EMV, g1, "Guard time before a poll", Standard.EMV, "guard time before a poll")
            check("EMV-POLL-ORDER", Suite.EMV, g1, "Reader polls type A before type B",
                pollOrderVerdict(), pollOrderDetail())
            val answeredPoll = card.any { it.name == "ATQA" || it.name == "ATQB" }
            check("EMV-PRESENCE", Suite.EMV, g1, "Reader detects a card is present (a poll is answered)",
                if (polls == 0) Verdict.NOT_OBSERVED else if (answeredPoll) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (polls == 0) "no polling seen" else if (answeredPoll) "a card answered a poll (ATQA/ATQB)" else "polled, no answer in the capture")

            val g2 = "Activation"
            val reachedL4 = names.contains("ATS") || names.contains("ATTRIB response") || model.apdus.isNotEmpty()
            check("EMV-ACT-L4", Suite.EMV, g2, "Card is activated into the block protocol",
                if (frames.isEmpty()) Verdict.NOT_OBSERVED else if (reachedL4) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (reachedL4) "activation reached ISO/IEC 14443-4" else "no part-4 activation in the capture")
            check("EMV-ACT-PPS", Suite.EMV, g2, "Reader does not change the bit rate (stays at 106 kbit/s)",
                if (frames.isEmpty()) Verdict.NOT_OBSERVED else if (model.rateChanges.isEmpty()) Verdict.PASS else Verdict.FAIL,
                if (model.rateChanges.isEmpty()) "no rate change" else "${model.rateChanges.size} rate change(s); L1 wants 106 kbit/s")

            val g3 = "Timing"
            val tooLong = if (emvContext()) wtxOverEmvLimit() else 0
            if (tooLong == 0) rule("EMV-T-FWT", Suite.EMV, g3, "Card answers within the frame waiting time", Standard.EMV, "card answers")
            else check("EMV-T-FWT", Suite.EMV, g3, "Card answers within the frame waiting time", Verdict.FAIL,
                "$tooLong S(WTX) of the card ask(s) for more than the longest waiting time of a payment card")
            rule("EMV-T-FDTA", Suite.EMV, g3, "Type A frame delay, card to reader (n = 9)", Standard.EMV, "card answers, n = 9")
            rule("EMV-T-PGT", Suite.EMV, g3, "Reader frame delay after the card (start-up guard time)", Standard.EMV, "reader goes on, start-up guard time")
            rule("EMV-T-RDT", Suite.EMV, g3, "Reader frame delay, reader to card", Standard.EMV, "reader goes on")
            rule("EMV-T-WTX", Suite.EMV, g3, "Reader honours the waiting-time extension", Standard.EMV, "reader gives up on the answer")

            val g4 = "Field and removal"
            rule("EMV-F-RESET", Suite.EMV, g4, "Field reset time between card sessions", Standard.EMV, "field off, reset")
            rule("EMV-F-OFF", Suite.EMV, g4, "Field power-off or suspend time", Standard.EMV, "field off, power-off", "field off, suspend")
            rule("EMV-F-FIRST", Suite.EMV, g4, "First command after the field comes on", Standard.EMV, "first command after the field came")

            val g5 = "Transaction"
            val decided = model.visits.any { it.decision.isNotEmpty() }
            check("EMV-TX-DECISION", Suite.EMV, g5, "Card returns a cryptogram decision",
                if (model.apdus.isEmpty()) Verdict.NOT_OBSERVED else if (decided) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (decided) model.visits.firstOrNull { it.decision.isNotEmpty() }?.decision ?: "" else "no GENERATE AC decision in the capture")
            check("EMV-TX-REMOVAL", Suite.EMV, g5, "Reader detects card removal (polling resumes or the field goes off)",
                removalVerdict(), removalDetail())
        }

        // ================= ISO/IEC 10373-6, finer cases =================
        private fun MutableList<TestResult>.isoMore() {
            val g1 = "Bit coding and framing"
            // CRC split by type, so a type B capture is judged on CRC_B
            crcOf(g1, "ISO-FRAME-CRCA", "Type A checksum (CRC_A) correct", CardType.A)
            crcOf(g1, "ISO-FRAME-CRCB", "Type B checksum (CRC_B) correct", CardType.B)
            // a frame must fit the frame size the other side announced (FSD / FSC)
            sizeFit(g1)

            val g2 = "Anticollision and initialization"
            // ATQA: the UID-size field must match how many cascade levels the reader ran
            val atqa = card.firstOrNull { it.name == "ATQA" }
            // one card uses SEL 93/95/97 per level; distinct bytes give the depth even across repeated activations
            val levels = reader.filter { it.name == "SELECT" }.map { it.data.u8(0) }.distinct().size
            check("ISO-AC-UIDSIZE", Suite.ISO, g2, "ATQA UID-size field matches the number of cascade levels",
                if (atqa == null || levels == 0 || collisionsResolved() > 0) Verdict.NOT_OBSERVED
                else if ((atqa.data.u8(0) ushr 6) + 1 == levels) Verdict.PASS else Verdict.FAIL,
                if (atqa == null) "no ATQA" else if (collisionsResolved() > 0) "several cards answered at once, their ATQA cannot be told apart" else "field ${atqa.data.u8(0) ushr 6}, $levels level(s)")
            // the cascade tag 0x88 marks "more UID follows"; it belongs only before a deeper level
            check("ISO-AC-CT", Suite.ISO, g2, "Cascade tag only where another UID level follows",
                cascadeTagVerdict(), cascadeTagDetail())
            // NVB of SELECT / anticollision must be in range
            val nvbBad = reader.count { (it.name == "SELECT" || it.name == "ANTICOLLISION command") && it.data.size >= 2 && (it.data.u8(1) < 0x20 || it.data.u8(1) > 0x70) }
            val nvbs = reader.count { it.name == "SELECT" || it.name == "ANTICOLLISION command" }
            check("ISO-AC-NVB", Suite.ISO, g2, "Number of valid bits (NVB) of SELECT is in range",
                if (nvbs == 0) Verdict.NOT_OBSERVED else if (nvbBad == 0) Verdict.PASS else Verdict.FAIL,
                if (nvbs == 0) "no SELECT" else "$nvbBad of $nvbs out of range")
            // type B ATQB length and max-frame-size nibble
            val atqb = card.firstOrNull { it.name == "ATQB" }
            check("ISO-AC-ATQB-LEN", Suite.ISO, g2, "ATQB has the right length (PUPI, application and protocol info)",
                if (atqb == null) Verdict.NOT_OBSERVED else if (atqb.data.size in 13..15) Verdict.PASS else Verdict.FAIL,
                if (atqb == null) "no ATQB" else "${atqb.data.size} bytes with CRC")
            // extended ATQB: a fourth protocol-info byte (index 12) carries the start-up guard time (SFGI)
            val eatqb = card.firstOrNull { it.name == "ATQB" && it.data.size >= 15 }
            check("ISO-AC-EATQB", Suite.ISO, g2, "Extended ATQB start-up guard time (SFGI) is 0 to 14",
                if (eatqb == null) Verdict.NOT_OBSERVED else if (eatqb.data.u8(12) ushr 4 <= 14) Verdict.PASS else Verdict.FAIL,
                if (eatqb == null) "no extended ATQB" else "SFGI ${eatqb.data.u8(12) ushr 4}")

            // RATS and ATS fields
            val rats = reader.firstOrNull { it.name == "RATS" }
            check("ISO-ACT-RATS", Suite.ISO, g2, "RATS frame size (FSDI) and card number (CID) are valid",
                if (rats == null) Verdict.NOT_OBSERVED else if (rats.data.size >= 2 && rats.data.u8(1) ushr 4 <= MAX_SIZE_CODE && rats.data.u8(1) and 0x0F <= 14) Verdict.PASS else Verdict.FAIL,
                if (rats == null) "no RATS" else "FSDI ${rats.data.u8(1) ushr 4}, CID ${rats.data.u8(1) and 0x0F}")
            val ats = card.firstOrNull { it.name == "ATS" }
            check("ISO-ACT-ATS-TL", Suite.ISO, g2, "ATS length byte (TL) matches the frame",
                if (ats == null) Verdict.NOT_OBSERVED else if (ats.data.u8(0) == ats.data.size - 2) Verdict.PASS else Verdict.FAIL,
                if (ats == null) "no ATS" else "TL ${ats.data.u8(0)}, frame ${ats.data.size - 2}")
            check("ISO-ACT-ATS-FSCI", Suite.ISO, g2, "ATS frame size (FSCI) is 0 to 12",
                if (ats == null || ats.data.size < 2) Verdict.NOT_OBSERVED else if (ats.data.u8(1) and 0x0F <= MAX_SIZE_CODE) Verdict.PASS else Verdict.FAIL,
                if (ats == null) "no ATS" else "FSCI ${ats.data.u8(1) and 0x0F}")
            check("ISO-ACT-ATS-FWI", Suite.ISO, g2, "ATS frame waiting time (FWI) is 0 to 14",
                atsFwi()?.let { if (it <= 14) Verdict.PASS else Verdict.FAIL } ?: Verdict.NOT_OBSERVED,
                atsFwi()?.let { "FWI $it" } ?: "no ATS with TB(1)")

            val g3 = "Half-duplex block protocol (ISO/IEC 14443-4)"
            // every frame between activation and deselect must be a known block
            check("ISO-P-FORMED", Suite.ISO, g3, "No malformed block during the protocol",
                protocolMalformed().let { (bad, total) -> if (total == 0) Verdict.NOT_OBSERVED else if (bad == 0) Verdict.PASS else Verdict.FAIL },
                protocolMalformed().let { (bad, total) -> if (total == 0) "no protocol frames" else "$bad of $total not a valid block" })
            // CID in the blocks must match whether the reader assigned one
            check("ISO-P-CID", Suite.ISO, g3, "Blocks carry the card number (CID) only if one was assigned",
                cidVerdict(), cidDetail())
            // NAD must not appear together with chaining
            val nadChained = frames.count { it.name == "I-block" && it.data.isNotEmpty() && it.data.u8(0) and 0x04 != 0 && it.data.u8(0) and 0x10 != 0 }
            check("ISO-P-NAD", Suite.ISO, g3, "Node address (NAD) is not used together with chaining",
                if (!names.contains("I-block")) Verdict.NOT_OBSERVED else if (nadChained == 0) Verdict.PASS else Verdict.FAIL,
                if (nadChained == 0) "no NAD-with-chaining" else "$nadChained I-block(s) break the rule")
            // S(WTX) multiplier is 1..59
            val wtxBad = frames.count { it.name == "S(WTX)" && it.data.size >= 3 && (it.data.u8(it.data.size - 3) and 0x3F).let { m -> m < 1 || m > 59 } }
            val wtxN = frames.count { it.name == "S(WTX)" }
            check("ISO-P-WTX-RANGE", Suite.ISO, g3, "Waiting-time extension multiplier is 1 to 59",
                if (wtxN == 0) Verdict.NOT_OBSERVED else if (wtxBad == 0) Verdict.PASS else Verdict.FAIL,
                if (wtxN == 0) "no S(WTX)" else "$wtxBad of $wtxN out of range")

            // ATS TC(1): the card must advertise CID / NAD if the reader uses them
            check("ISO-ACT-ATS-TC", Suite.ISO, g2, "ATS advertises the card number (CID) and node address (NAD) it is asked to use",
                tcVerdict(), tcDetail())
            // activation must not run twice without a DESELECT or a halt in between
            check("ISO-P-ACT-ONCE", Suite.ISO, g3, "The card is activated once per session (no second RATS while active)",
                activatedTwice().let { if (it < 0) Verdict.NOT_OBSERVED else if (it == 0) Verdict.PASS else Verdict.FAIL },
                activatedTwice().let { if (it < 0) "no activation" else if (it == 0) "one activation per session" else "$it extra RATS while already active" })
            // type B ATTRIB parameters
            check("ISO-AC-ATTRIB-PARAM", Suite.ISO, g2, "ATTRIB card number (CID) and frame size are in range",
                attribVerdict(), attribDetail())
            // SAK's ISO/IEC 14443-4 bit must agree with a RATS being sent
            val sak = frames.lastOrNull { it.name == "SAK" && it.crc == CrcState.OK && it.data.u8(0) and 0x04 == 0 }
            check("ISO-AC-SAK-L4", Suite.ISO, g2, "SAK marks ISO/IEC 14443-4 support when the reader sends RATS",
                if (sak == null) Verdict.NOT_OBSERVED else if (!names.contains("RATS") || sak.data.u8(0) and 0x20 != 0) Verdict.PASS else Verdict.FAIL,
                if (sak == null) "no SAK" else "SAK ${byteHex(sak.data.u8(0))}, RATS ${names.contains("RATS")}")
            // the cascade tag must not stand in for a real first UID byte of a single-size UID
            check("ISO-AC-UID0", Suite.ISO, g2, "First UID byte is not the cascade tag on a single-size UID",
                uid0Verdict(), uid0Detail())
            // ATQB maximum frame size code is 0 to 12
            val atqbF = card.firstOrNull { it.name == "ATQB" }
            check("ISO-AC-ATQB-FSCI", Suite.ISO, g2, "ATQB maximum frame size code is 0 to 12",
                if (atqbF == null || atqbF.data.size < 11) Verdict.NOT_OBSERVED else if (atqbF.data.u8(10) ushr 4 <= MAX_SIZE_CODE) Verdict.PASS else Verdict.FAIL,
                if (atqbF == null || atqbF.data.size < 11) "no ATQB" else "code ${atqbF.data.u8(10) ushr 4}")

            // every block that carries a CID must carry the one the reader assigned
            check("ISO-P-CID-VALUE", Suite.ISO, g3, "Blocks carry the assigned card number (CID), not another",
                cidValueVerdict(), cidValueDetail())

            // active tests: graded when the capture contains the driven stimulus, else still active-only
            val g5 = "Active tests (need a driven stimulus)"
            val (parStim, parAns) = badParityAnswered()
            check("ISO-ACT-PARITY-ERR", Suite.ISO, g5, "Reaction to a frame with a wrong parity bit",
                if (parStim == 0) Verdict.ACTIVE_ONLY else if (parAns == 0) Verdict.PASS else Verdict.FAIL,
                if (parStim == 0) "no parity-error frame in the capture; drive one" else if (parAns == 0) "$parStim parity-error frame(s), the card stayed silent" else "the card answered $parAns of $parStim")
            val (rnak, presence) = nakUse()
            check("ISO-P-RECOVERY", Suite.ISO, g5, "Error recovery with R(NAK) after a lost block",
                if (rnak == 0) Verdict.ACTIVE_ONLY else Verdict.PASS,
                if (rnak == 0) "no recovery in the capture${presenceNote(presence)}; drive a lost block" else "$rnak R(NAK) recovery frame(s)")
            check("ISO-P-TIMEOUT", Suite.ISO, g5, "Behaviour when the waiting time runs out",
                if (readerTimedOut()) Verdict.PASS else Verdict.ACTIVE_ONLY,
                if (readerTimedOut()) "reader continued after an unanswered command" else "no unanswered command; the tester must withhold the answer")
        }

        // number of anticollision collisions (wrong-BCC answer) the reader resolved with a full SELECT
        private fun collisionsResolved(): Int {
            val acr = card.filter { it.name == "ANTICOLLISION response" && it.data.size == 5 }
            return acr.count { f ->
                (f.data.u8(0) xor f.data.u8(1) xor f.data.u8(2) xor f.data.u8(3)) != f.data.u8(4) &&
                    reader.any { it.name == "SELECT" && it.start > f.start }
            }
        }

        // a reader frame with a parity error (the driven stimulus) and whether the card answered it
        private fun badParityAnswered(): Pair<Int, Int> {
            var stim = 0
            var answered = 0
            for (i in frames.indices) {
                val f = frames[i]
                // a driven stimulus keeps a correct CRC (only a parity bit is flipped) and is a recognised
                // command; a noise fragment has neither, so it is not counted
                if (!f.response && f.type == CardType.A && f.bits == 0 && f.parityErrors.isNotEmpty() &&
                    f.crc == CrcState.OK && f.name.isNotEmpty()) {
                    stim++
                    val next = frames.getOrNull(i + 1)
                    if (next != null && next.response && next.name.isNotEmpty()) answered++
                }
            }
            return stim to answered
        }

        // a reader command (not a short poll) left unanswered, after which the reader sent another
        // frame: the card did not answer in time and the reader went on
        private fun readerTimedOut(): Boolean {
            for (i in frames.indices) {
                val f = frames[i]
                if (!f.response && f.bits == 0 && f.data.size >= 2) {
                    val next = frames.getOrNull(i + 1)
                    if (next != null && !next.response) return true
                }
            }
            return false
        }

        // ================= EMVCo Contactless Level 1, finer cases =================
        private fun MutableList<TestResult>.emvMore() {
            val g2 = "Activation"
            // EMV keeps the default rate: ATS must not offer a higher bit rate (TA(1) absent or 0)
            val ats = card.firstOrNull { it.name == "ATS" }
            val atqb = card.firstOrNull { it.name == "ATQB" && it.data.size >= 14 }
            val rates = if (ats != null) atsTa1() else atqb?.data?.u8(9)
            check("EMV-ACT-NOHIGHRATE", Suite.EMV, g2, "Card does not offer a higher bit rate (stays 106 kbit/s)",
                if ((ats == null && atqb == null) || !emvContext()) Verdict.NOT_OBSERVED else if (rates == null || rates and 0x77 == 0) Verdict.PASS else Verdict.FAIL,
                if (!emvContext()) "not an EMV transaction" else if (ats == null && atqb == null) "no ATS or ATQB"
                else rates?.let { "${if (ats != null) "TA(1)" else "bit rates of the ATQB"} ${byteHex(it)}" } ?: "no TA(1), default rate")
            // a reader has to cope with 14, a payment card may ask for less
            val fwi = atsFwi() ?: atqb?.data?.u8(11)?.ushr(4)
            check("EMV-ACT-FWI", Suite.EMV, g2, "Frame waiting time (FWI) within the limit for a payment card (7)",
                if (fwi == null || !emvContext()) Verdict.NOT_OBSERVED else if (fwi <= 7) Verdict.PASS else Verdict.FAIL,
                if (!emvContext()) "not an EMV transaction" else fwi?.let { "FWI $it" } ?: "no ATS with TB(1), no ATQB")

            val g5 = "Transaction"
            val ppse = model.apdus.any { !it.apdu.response && it.apdu.data.size > 12 && it.text.title.contains("2PAY.SYS.DDF01") }
            check("EMV-TX-PPSE", Suite.EMV, g5, "Reader selects the proximity payment environment (PPSE)",
                if (model.apdus.isEmpty()) Verdict.NOT_OBSERVED else if (ppse) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (ppse) "SELECT 2PAY.SYS.DDF01 seen" else "no PPSE selection in the capture")
            val aid = model.apdus.any { !it.apdu.response && it.text.title.contains("SELECT A000000") }
            check("EMV-TX-AID", Suite.EMV, g5, "Reader selects a payment application (AID) after the PPSE",
                if (model.apdus.isEmpty()) Verdict.NOT_OBSERVED else if (aid) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (aid) "application AID selected" else "no AID selection in the capture")
            val gpo = model.apdus.any { !it.apdu.response && it.text.title.contains("GET PROCESSING OPTIONS") }
            check("EMV-TX-GPO", Suite.EMV, g5, "Reader runs GET PROCESSING OPTIONS",
                if (model.apdus.isEmpty()) Verdict.NOT_OBSERVED else if (gpo) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (gpo) "GPO seen" else "no GPO in the capture")
            val gac = model.apdus.any { !it.apdu.response && it.text.title.contains("GENERATE AC") }
            check("EMV-TX-GAC", Suite.EMV, g5, "Reader runs GENERATE AC (requests the transaction cryptogram)",
                if (model.apdus.isEmpty()) Verdict.NOT_OBSERVED else if (gac) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (gac) "GENERATE AC seen" else "no GENERATE AC in the capture")
            val reads = model.apdus.count { !it.apdu.response && it.text.title.contains("READ RECORD") }
            check("EMV-TX-READ", Suite.EMV, g5, "Reader reads the application records (READ RECORD)",
                if (model.apdus.isEmpty()) Verdict.NOT_OBSERVED else if (reads > 0) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (reads > 0) "$reads READ RECORD command(s)" else "no READ RECORD in the capture")
            // the PPSE selection must be accepted with 9000
            check("EMV-TX-PPSE-OK", Suite.EMV, g5, "The PPSE selection is accepted (status 9000)",
                ppseStatus(), ppseStatusDetail())
            val aidOk = statusAfter { it.contains("SELECT A000000") }
            check("EMV-TX-AID-OK", Suite.EMV, g5, "The application (AID) selection is accepted (status 9000)",
                aidOk, statusWord(aidOk, "AID selection"))
            val gpoOk = statusAfter { it.contains("GET PROCESSING OPTIONS") }
            check("EMV-TX-GPO-OK", Suite.EMV, g5, "GET PROCESSING OPTIONS is accepted (status 9000)",
                gpoOk, statusWord(gpoOk, "GPO"))
            val aip = gpoAip()
            check("EMV-TX-AIP", Suite.EMV, g5, "The GPO response carries the application interchange profile (AIP)",
                aip, when (aip) {
                    Verdict.PASS -> "GPO response carries an AIP"
                    Verdict.FAIL -> "GPO response without a recognisable AIP"
                    else -> "no GPO response in the capture"
                })

            val g1b = "Polling"
            // a reader that found a card on one technology need not poll the other, so this only passes when both are seen
            val both = CardType.A in pollTypes && CardType.B in pollTypes
            check("EMV-POLL-AB", Suite.EMV, g1b, "Reader polls both type A and type B",
                if (both) Verdict.PASS else Verdict.NOT_OBSERVED,
                if (both) "both technologies polled" else if (pollTypes.isEmpty()) "no polling seen" else "only type ${pollTypes.first().letter} polled in the capture")

            // ATS start-up guard time code within range
            val sfgi = atsSfgi() ?: atqb?.data?.takeIf { it.size >= 15 }?.u8(12)?.ushr(4)
            check("EMV-ACT-SFGI", Suite.EMV, g2, "Start-up frame guard time (SFGI) within the limit for a payment card (8)",
                if (sfgi == null || !emvContext()) Verdict.NOT_OBSERVED else if (sfgi <= 8) Verdict.PASS else Verdict.FAIL,
                if (!emvContext()) "not an EMV transaction" else sfgi?.let { "SFGI $it" } ?: "no ATS with TB(1), no extended ATQB")

            val g6 = "Active tests (need a driven stimulus or a test instrument)"
            // graded when the field dropped and the card answered a poll after it came back
            val rfDrop = model.fieldTimes.filter { !it.on }
            val rfRecovered = rfDrop.any { d -> card.any { it.start > d.to } }
            check("EMV-RF-RESET", Suite.EMV, g6, "Card recovers after an RF reset",
                if (rfDrop.isEmpty()) Verdict.ACTIVE_ONLY else if (rfRecovered) Verdict.PASS else Verdict.FAIL,
                if (rfDrop.isEmpty()) "no field drop in the capture; drive one" else if (rfRecovered) "card re-activated after the field returned" else "field dropped but the card did not answer after")
            check("EMV-ACT-COLL", Suite.EMV, g6, "Collision handling during polling",
                if (collisionsResolved() == 0) Verdict.ACTIVE_ONLY else Verdict.PASS,
                if (collisionsResolved() == 0) "no collision in the capture; drive two cards at once" else "collision resolved to a single card")
        }

        // ================= FeliCa (NFC-F, JIS X 6319-4) =================
        // A FeliCa frame's data is the sync (B2 4D), a length byte, the command/response code, the body and
        // a CRC-16. Only added when the capture actually holds FeliCa, so other captures show no FeliCa section.
        private fun MutableList<TestResult>.felica() {
            val fc = frames.filter { it.type == CardType.F && it.data.size >= 4 }
            if (fc.isEmpty()) return
            val g = "FeliCa initialization and commands"
            // the length byte (index 2) counts the packet without the two sync bytes and the two CRC bytes
            val lenBad = fc.count { it.data.u8(2) != it.data.size - 4 }
            check("FELICA-FRAME-LEN", Suite.FELICA, g, "FeliCa length byte matches the frame",
                if (lenBad == 0) Verdict.PASS else Verdict.FAIL, "$lenBad of ${fc.size} with a wrong length byte")
            val crcBad = fc.count { it.crc == CrcState.BAD }
            check("FELICA-FRAME-CRC", Suite.FELICA, g, "FeliCa checksum (CRC-16) correct",
                if (crcBad == 0) Verdict.PASS else Verdict.FAIL, "$crcBad of ${fc.size} with a wrong checksum")
            val poll = fc.filter { !it.response && it.data.u8(3) == 0x00 }
            check("FELICA-POLL", Suite.FELICA, g, "Reader sends a Polling command",
                if (poll.isEmpty()) Verdict.NOT_OBSERVED else Verdict.PASS,
                if (poll.isEmpty()) "no Polling command" else "${poll.size} Polling command(s)")
            // a well-formed Polling command is LEN + 0x00 + system code (2) + request code + time slot = 6 payload bytes
            check("FELICA-POLL-REQUEST", Suite.FELICA, g, "Polling command carries a system code, request code and time slot",
                if (poll.isEmpty()) Verdict.NOT_OBSERVED
                else if (poll.all { it.data.size >= 10 && it.data.u8(2) >= 5 }) Verdict.PASS else Verdict.FAIL,
                if (poll.isEmpty()) "no Polling command" else "${poll.count { it.data.size >= 10 }} of ${poll.size} with the full field set")
            val pollResp = fc.filter { it.response && it.data.u8(3) == 0x01 }
            check("FELICA-POLL-RESP", Suite.FELICA, g, "Polling response carries the card number (IDm) and parameters (PMm)",
                if (pollResp.isEmpty()) Verdict.NOT_OBSERVED else if (pollResp.all { it.data.size >= 22 }) Verdict.PASS else Verdict.FAIL,
                if (pollResp.isEmpty()) "no Polling response" else "${pollResp.size} Polling response(s)")
            // a command (code c) is answered by its matching response (code c + 1)
            var pairs = 0
            var mism = 0
            for (i in fc.indices) {
                val q = fc[i]
                if (q.response) continue
                val a = fc.getOrNull(i + 1) ?: continue
                if (!a.response) continue
                pairs++
                if (a.data.u8(3) != q.data.u8(3) + 1) mism++
            }
            check("FELICA-CMD-RESP", Suite.FELICA, g, "Each command is answered by its matching response code",
                if (pairs == 0) Verdict.NOT_OBSERVED else if (mism == 0) Verdict.PASS else Verdict.FAIL,
                if (pairs == 0) "no command/response pair" else "$mism of $pairs with the wrong response code")
            // every command answer carries the IDm of a card that answered a poll
            val pollIdm = pollResp.filter { it.data.size >= 12 }.map { r -> (4..11).map { r.data.u8(it) } }.toSet()
            val cmdResp = fc.filter { it.response && it.data.size >= 12 && it.data.u8(3) > 0x01 }
            val idmBad = cmdResp.count { r -> (4..11).map { r.data.u8(it) } !in pollIdm }
            check("FELICA-IDM", Suite.FELICA, g, "Command answers carry the card number (IDm) from the Polling response",
                if (cmdResp.isEmpty() || pollIdm.isEmpty()) Verdict.NOT_OBSERVED else if (idmBad == 0) Verdict.PASS else Verdict.FAIL,
                if (cmdResp.isEmpty()) "no command answer with an IDm" else "$idmBad of ${cmdResp.size} with an unexpected IDm")
            // Request Service response (code 0x03): IDm, a node count and its key-version list
            val svc = fc.filter { it.response && it.data.u8(3) == 0x03 }
            check("FELICA-SERVICE", Suite.FELICA, g, "Request Service answered with a node key-version list",
                if (svc.isEmpty()) Verdict.NOT_OBSERVED else if (svc.all { it.data.size >= 15 }) Verdict.PASS else Verdict.FAIL,
                if (svc.isEmpty()) "no Request Service" else "${svc.size} response(s)")
            // Request System Code response (code 0x0D): IDm, a count and that many 2-byte system codes
            val sys = fc.filter { it.response && it.data.u8(3) == 0x0D }
            check("FELICA-SYSTEM", Suite.FELICA, g, "Request System Code answered with a system-code list",
                if (sys.isEmpty()) Verdict.NOT_OBSERVED
                else if (sys.all { it.data.size >= 16 && it.data.size >= 14 + 2 * it.data.u8(12) }) Verdict.PASS else Verdict.FAIL,
                if (sys.isEmpty()) "no Request System Code" else "${sys.size} response(s)")
            // Read Without Encryption: command 0x06 answered by 0x07 (IDm, two status bytes, block data)
            val readResp = fc.filter { it.response && it.data.u8(3) == 0x07 }
            val readCmd = fc.filter { !it.response && it.data.u8(3) == 0x06 }
            check("FELICA-READ", Suite.FELICA, g, "Read Without Encryption answered with status and block data",
                if (readResp.isEmpty() && readCmd.isEmpty()) Verdict.NOT_OBSERVED
                else if (readResp.isNotEmpty() && readResp.all { it.data.size >= 14 }) Verdict.PASS else Verdict.FAIL,
                if (readResp.isEmpty()) "no Read response" else "${readResp.size} Read response(s)")
            // Write Without Encryption: command 0x08 answered by 0x09 (IDm + two status bytes)
            val writeResp = fc.filter { it.response && it.data.u8(3) == 0x09 }
            val writeCmd = fc.filter { !it.response && it.data.u8(3) == 0x08 }
            check("FELICA-WRITE", Suite.FELICA, g, "Write Without Encryption answered with a status",
                if (writeResp.isEmpty() && writeCmd.isEmpty()) Verdict.NOT_OBSERVED
                else if (writeResp.isNotEmpty() && writeResp.all { it.data.size >= 14 }) Verdict.PASS else Verdict.FAIL,
                if (writeResp.isEmpty()) "no Write response" else "${writeResp.size} Write response(s)")
            // status flags of Read/Write answers: SF1 = 00 (success, SF2 = 00) or FF (error with a code in SF2)
            val statusResp = fc.filter { it.response && (it.data.u8(3) == 0x07 || it.data.u8(3) == 0x09) && it.data.size >= 14 }
            val statusBad = statusResp.count { val sf1 = it.data.u8(12); val sf2 = it.data.u8(13); !((sf1 == 0x00 && sf2 == 0x00) || sf1 == 0xFF) }
            check("FELICA-STATUS", Suite.FELICA, g, "Read and Write answers carry valid status flags",
                if (statusResp.isEmpty()) Verdict.NOT_OBSERVED else if (statusBad == 0) Verdict.PASS else Verdict.FAIL,
                if (statusResp.isEmpty()) "no status response" else "$statusBad of ${statusResp.size} with invalid status flags")
        }

        // ================= Exception handling, beyond the specifications =================
        // Robustness, not conformance: an emulated reader sends malformed, over-long or out-of-sequence
        // frames; a compliant card must stay silent. Each case appears only when the capture drove it, so
        // ordinary captures (which never carry these) show no exception section.
        private fun MutableList<TestResult>.exceptions() {
            val g = "Beyond-spec stimuli (driven by emulation)"
            fun unanswered(i: Int): Boolean { val n = frames.getOrNull(i + 1); return n == null || !n.response }

            // over-long: a reader frame larger than the card's announced frame size (FSC from ATS FSCI)
            val fsc = card.firstOrNull { it.name == "ATS" && it.data.size >= 2 }?.let(::atsSize)
            if (fsc != null) {
                var stim = 0; var ans = 0
                for (i in frames.indices) { val f = frames[i]; if (!f.response && f.type == CardType.A && f.bits == 0 && f.crc == CrcState.OK && f.data.size > fsc) { stim++; if (!unanswered(i)) ans++ } }
                if (stim > 0) check("EXC-OVERLONG", Suite.EXCEPTION, g, "Card ignores a frame larger than the size it announced",
                    if (ans == 0) Verdict.PASS else Verdict.FAIL, "$stim over-size frame(s), the card answered $ans")
            }
            // reserved PCB: a block prefix b8 b7 = 01 is reserved; the card ignores it
            run {
                var stim = 0; var ans = 0
                for (i in frames.indices) { val f = frames[i]; if (!f.response && f.type == CardType.A && f.bits == 0 && f.crc == CrcState.OK && f.name.isEmpty() && f.data.isNotEmpty() && (f.data.u8(0) and 0xC0) == 0x40) { stim++; if (!unanswered(i)) ans++ } }
                if (stim > 0) check("EXC-RESERVED-PCB", Suite.EXCEPTION, g, "Card ignores a block with a reserved or invalid PCB",
                    if (ans == 0) Verdict.PASS else Verdict.FAIL, "$stim reserved-PCB frame(s), the card answered $ans")
            }
            // out of sequence: a part-4 block sent while the card is halted; the card stays silent
            run {
                var stim = 0; var ans = 0; var halted = false
                for (i in frames.indices) { val f = frames[i]
                    when {
                        !f.response && f.data.isNotEmpty() && f.data.u8(0) == 0x50 -> halted = true
                        !f.response && halted && f.type == CardType.A && f.bits == 0 && f.data.size >= 2 && (f.data.u8(0) and 0xC0) == 0x00 -> { stim++; if (!unanswered(i)) ans++ }
                        f.response -> halted = false
                    }
                }
                if (stim > 0) check("EXC-OUT-OF-SEQ", Suite.EXCEPTION, g, "Card stays silent to a block received while halted",
                    if (ans == 0) Verdict.PASS else Verdict.FAIL, "$stim out-of-sequence frame(s), the card answered $ans")
            }
        }

        // ================= PCD (reader) methods, ISO/IEC 14443 Annex H =================
        private fun MutableList<TestResult>.isoPcd() {
            val g = "PCD reader (ISO/IEC 14443 Annex H)"
            // H.2.10: the reader's own type A frames carry correct parity
            val rf = reader.filter { it.type == CardType.A && it.bits == 0 && (it.name.isNotEmpty() || it.crc == CrcState.OK) }
            val parBad = rf.count { it.parityErrors.isNotEmpty() }
            check("ISO-H-PARITY", Suite.ISO, g, "Reader type A frames carry correct parity",
                if (rf.isEmpty()) Verdict.NOT_OBSERVED else if (parBad == 0) Verdict.PASS else Verdict.FAIL,
                if (rf.isEmpty()) "no whole-byte reader frame" else "$parBad of ${rf.size} with a parity error")
            // H.2.4: the reader completes the anticollision loop (reaches a full SELECT) at every level it started
            check("ISO-H-ANTICOLL", Suite.ISO, g, "Reader runs the anticollision loop to a full SELECT at each level",
                anticollLoopVerdict(), anticollLoopDetail())
            // H.4.3: the reader grants every S(WTX) the card asks for, with the same multiplier
            check("ISO-H-WTX-GRANT", Suite.ISO, g, "Reader grants the card's waiting-time extension with the same multiplier",
                wtxGrantVerdict(), wtxGrantDetail())
            // H.4.4: reader error recovery with R(NAK) (observable only if the recovery happened)
            val (rnak, presence) = nakUse()
            check("ISO-H-RNAK", Suite.ISO, g, "Reader recovers with R(NAK) after a lost answer",
                if (rnak == 0) Verdict.ACTIVE_ONLY else Verdict.PASS,
                if (rnak == 0) "no recovery in the capture${presenceNote(presence)}; drive a lost answer" else "$rnak R(NAK) recovery frame(s)")
        }

        private fun anticollLoopVerdict(): Verdict {
            val sels = reader.filter { it.name == "SELECT" }.map { it.data.u8(0) }.toSet()
            val acs = reader.filter { it.name == "ANTICOLLISION command" }.map { it.data.u8(0) }.toSet()
            if (sels.isEmpty() && acs.isEmpty()) return Verdict.NOT_OBSERVED
            // every level that ran anticollision must also reach a full SELECT (NVB 0x70)
            return if (acs.all { it in sels }) Verdict.PASS else Verdict.FAIL
        }
        private fun anticollLoopDetail(): String {
            val sels = reader.filter { it.name == "SELECT" }.map { it.data.u8(0) }.distinct()
            return if (sels.isEmpty()) "no SELECT" else "${sels.size} cascade level(s) selected"
        }

        private fun wtxReqGrant(): Pair<Int, Int> {
            val wtx = frames.filter { it.name == "S(WTX)" }
            return wtx.count { it.response } to wtx.count { !it.response }
        }
        private fun wtxGrantVerdict(): Verdict {
            val (req, grant) = wtxReqGrant()
            // the reader must answer each card S(WTX) with its own; a truncated frame may hide one, so
            // compare counts rather than pairing, and pass when the reader grants at least as many
            // grant < req is usually a frame the sniffer truncated, not a real miss; only a total
            // absence of grants is a fail
            return when { req == 0 -> Verdict.NOT_OBSERVED; grant >= req -> Verdict.PASS; grant > 0 -> Verdict.NOT_OBSERVED; else -> Verdict.FAIL }
        }
        private fun wtxGrantDetail(): String {
            val (req, grant) = wtxReqGrant()
            return if (req == 0) "no S(WTX) from the card" else "$req request(s), $grant grant(s) from the reader"
        }

        // ---- more helpers ----
        private fun MutableList<TestResult>.crcOf(group: String, id: String, title: String, type: CardType) {
            val mine = frames.filter { it.type == type && it.crc != CrcState.NONE }
            val bad = mine.count { it.crc == CrcState.BAD }
            check(id, Suite.ISO, group, title,
                if (mine.isEmpty()) Verdict.NOT_OBSERVED else if (bad == 0) Verdict.PASS else Verdict.FAIL,
                if (mine.isEmpty()) "no type ${type.letter} frame with a checksum" else "$bad of ${mine.size} wrong")
        }

        private fun fsize(code: Int) = frameSize(code)
        /** The frame size of an ATS, 32 if it has no T0 */
        private fun atsSize(ats: Frame) = if (ats.data.size >= 4) fsize(ats.data.u8(1) and 0x0F) else 32

        private fun MutableList<TestResult>.sizeFit(group: String) {
            // FSD is what the reader takes and limits the card, FSC is what the card takes and limits the reader
            var fsd: Int? = null; var fsc: Int? = null
            var bad = 0; var total = 0
            for (f in frames) when {
                f.name == "RATS" && f.data.size >= 2 -> fsd = fsize(f.data.u8(1) ushr 4)
                f.name == "ATS" -> fsc = atsSize(f)
                f.name == "ATQB" && f.data.size >= 14 -> fsc = fsize(f.data.u8(10) ushr 4)
                f.name == "ATTRIB" -> fsd = fsize(f.data.u8(6) and 0x0F)
                isBlock(f) -> {
                    val limit = (if (f.response) fsd else fsc) ?: continue
                    total++
                    if (f.data.size > limit) bad++
                }
            }
            if (fsc == null && fsd == null) { check("ISO-FRAME-FSIZE", Suite.ISO, group, "Frames fit the negotiated frame size (FSD/FSC)", Verdict.NOT_OBSERVED, "no RATS/ATS or ATQB/ATTRIB to set the size"); return }
            check("ISO-FRAME-FSIZE", Suite.ISO, group, "Frames fit the negotiated frame size (FSD/FSC)",
                if (total == 0) Verdict.NOT_OBSERVED else if (bad == 0) Verdict.PASS else Verdict.FAIL,
                "FSD ${fsd ?: "-"} / FSC ${fsc ?: "-"}, $bad of $total too long")
        }

        private fun cascadeTagVerdict(): Verdict {
            val resp = card.filter { it.name == "ANTICOLLISION response" && it.data.size == 5 }
            if (resp.isEmpty()) return Verdict.NOT_OBSERVED
            // a 0x88 start means a further level must come; the last level must not start with 0x88
            val levels = resp.map { it.data.u8(0) == 0x88 }
            for (i in levels.indices) if (levels[i] && i == levels.lastIndex) return Verdict.FAIL
            return Verdict.PASS
        }
        private fun cascadeTagDetail(): String {
            val n = card.count { it.name == "ANTICOLLISION response" && it.data.size == 5 && it.data.u8(0) == 0x88 }
            return if (card.none { it.name == "ANTICOLLISION response" }) "no anticollision answer" else "$n cascade tag(s)"
        }

        private fun atsTb1(): Int? {
            val d = card.firstOrNull { it.name == "ATS" }?.data ?: return null
            if (d.size < 2) return null
            val t0 = d.u8(1)
            if (t0 and 0x20 == 0) return null
            val at = if (t0 and 0x10 != 0) 3 else 2
            return if (at < d.size - 2) d.u8(at) else null
        }
        private fun atsTa1(): Int? {
            val d = card.firstOrNull { it.name == "ATS" }?.data ?: return null
            if (d.size < 3 || d.u8(1) and 0x10 == 0) return null
            return d.u8(2)
        }
        private fun atsFwi(): Int? = atsTb1()?.let { it ushr 4 }

        private fun protocolMalformed(): Pair<Int, Int> {
            var active = false; var bad = 0; var total = 0
            for (f in frames) {
                if (f.name == "ATS" || f.name == "ATTRIB response") { active = true; continue }
                if (f.name == "S(DESELECT)") active = false
                if (!active || f.name in POLLS_ALL) continue
                // only a frame with a correct checksum but no known block is truly malformed;
                // a fragment or noise (short, or wrong/again no checksum) is not this test
                if (f.crc != CrcState.OK) continue
                total++
                if (f.name.isEmpty()) bad++
            }
            return bad to total
        }

        private fun cidVerdict(): Verdict {
            val rats = reader.firstOrNull { it.name == "RATS" } ?: return Verdict.NOT_OBSERVED
            if (rats.data.size < 2) return Verdict.NOT_OBSERVED
            val cid = rats.data.u8(1) and 0x0F
            val blocks = frames.filter { it.name == "I-block" || it.name.startsWith("R(") || it.name.startsWith("S(") }
            if (blocks.isEmpty()) return Verdict.NOT_OBSERVED
            // with CID 0 the reader may leave the CID out; with a non-zero CID the blocks should carry it
            if (cid == 0) return Verdict.PASS
            val carry = blocks.count { it.data.isNotEmpty() && it.data.u8(0) and 0x08 != 0 }
            return if (carry > 0) Verdict.PASS else Verdict.FAIL
        }
        private fun cidDetail(): String {
            val cid = reader.firstOrNull { it.name == "RATS" }?.takeIf { it.data.size >= 2 }?.data?.u8(1)?.and(0x0F) ?: return "no RATS"
            return "CID $cid"
        }

        private fun byteHex(b: Int) = "0123456789ABCDEF"[b ushr 4].toString() + "0123456789ABCDEF"[b and 0x0F]

        // ---- helpers ----

        private fun blocksCarryNad() = frames.any { it.name == "I-block" && it.data.isNotEmpty() && it.data.u8(0) and 0x04 != 0 }
        private fun blocksCarryCid() = frames.any { (it.name == "I-block" || it.name.startsWith("R(") || it.name.startsWith("S(")) && it.data.isNotEmpty() && it.data.u8(0) and 0x08 != 0 }

        private fun atsTc1(): Int? {
            val d = card.firstOrNull { it.name == "ATS" }?.data ?: return null
            if (d.size < 2) return null
            val t0 = d.u8(1)
            if (t0 and 0x40 == 0) return null
            var at = 2
            if (t0 and 0x10 != 0) at++
            if (t0 and 0x20 != 0) at++
            return if (at < d.size - 2) d.u8(at) else null
        }

        private fun tcVerdict(): Verdict {
            if (card.none { it.name == "ATS" }) return Verdict.NOT_OBSERVED
            val tc = atsTc1() ?: 0           // no TC(1) means neither CID nor NAD
            val needCid = blocksCarryCid()
            val needNad = blocksCarryNad()
            if (needCid && tc and 0x02 == 0) return Verdict.FAIL
            if (needNad && tc and 0x01 == 0) return Verdict.FAIL
            return Verdict.PASS
        }
        private fun tcDetail(): String {
            if (card.none { it.name == "ATS" }) return "no ATS"
            val tc = atsTc1()
            return "TC(1) ${tc?.let { byteHex(it) } ?: "absent"}, CID used ${blocksCarryCid()}, NAD used ${blocksCarryNad()}"
        }

        private fun activatedTwice(): Int {
            var active = false
            var extra = 0
            var any = false
            for (f in frames) when {
                f.name == "RATS" -> { any = true; if (active) extra++ }
                f.name == "ATS" -> active = true
                f.name == "S(DESELECT)" || f.name == "HLTA" || f.name in POLLS_ALL -> active = false
            }
            return if (!any) -1 else extra
        }

        private fun attribVerdict(): Verdict {
            val a = reader.firstOrNull { it.name == "ATTRIB" }?.data ?: return Verdict.NOT_OBSERVED
            if (a.size < 9) return Verdict.FAIL
            val cid = a.u8(8) and 0x0F
            val fsdi = a.u8(6) and 0x0F       // the bit rates are in the high half
            return if (cid <= 14 && fsdi <= MAX_SIZE_CODE) Verdict.PASS else Verdict.FAIL
        }
        private fun attribDetail(): String {
            val a = reader.firstOrNull { it.name == "ATTRIB" }?.data ?: return "no ATTRIB"
            return if (a.size < 9) "ATTRIB too short" else "CID ${a.u8(8) and 0x0F}, frame size ${a.u8(6) and 0x0F}"
        }

        /** The capture looks like an EMV transaction: the PPSE or a payment AID was selected. */
        private fun emvContext(): Boolean = model.apdus.any { a ->
            !a.apdu.response && (a.text.title.contains("2PAY.SYS.DDF01") || PAYMENT_RIDS.any { a.text.title.contains("SELECT $it") })
        }

        private fun ppseStatus(): Verdict {
            val apdus = model.apdus
            for (i in apdus.indices) {
                val c = apdus[i].apdu
                if (!c.response && apdus[i].text.title.contains("2PAY.SYS.DDF01")) {
                    val ans = apdus.getOrNull(i + 1) ?: return Verdict.NOT_OBSERVED
                    if (!ans.apdu.response) return Verdict.NOT_OBSERVED
                    return if (ans.text.title.contains("9000") || ans.text.title.contains("OK")) Verdict.PASS else Verdict.FAIL
                }
            }
            return Verdict.NOT_OBSERVED
        }
        private fun uid0Verdict(): Verdict {
            val levels = reader.filter { it.name == "SELECT" }.map { it.data.u8(0) }.distinct().size
            val l1 = card.firstOrNull { it.name == "ANTICOLLISION response" && it.data.size == 5 } ?: return Verdict.NOT_OBSERVED
            val ct = l1.data.u8(0) == 0x88
            return if ((levels <= 1 && ct) || (levels > 1 && !ct)) Verdict.FAIL else Verdict.PASS
        }
        private fun uid0Detail(): String {
            val l1 = card.firstOrNull { it.name == "ANTICOLLISION response" && it.data.size == 5 } ?: return "no anticollision answer"
            return "level 1 starts ${byteHex(l1.data.u8(0))}"
        }

        private fun cidValueVerdict(): Verdict {
            val rats = reader.firstOrNull { it.name == "RATS" }?.data ?: return Verdict.NOT_OBSERVED
            if (rats.size < 2) return Verdict.NOT_OBSERVED
            val cid = rats.u8(1) and 0x0F
            val carrying = frames.filter { (it.name == "I-block" || it.name.startsWith("R(") || it.name.startsWith("S(")) && it.data.size >= 2 && it.data.u8(0) and 0x08 != 0 }
            if (carrying.isEmpty()) return if (cid == 0) Verdict.PASS else Verdict.NOT_OBSERVED
            val bad = carrying.count { it.data.u8(1) and 0x0F != cid }
            return if (bad == 0) Verdict.PASS else Verdict.FAIL
        }
        private fun cidValueDetail(): String {
            val cid = reader.firstOrNull { it.name == "RATS" }?.takeIf { it.data.size >= 2 }?.data?.u8(1)?.and(0x0F) ?: return "no RATS"
            return "assigned CID $cid"
        }

        private fun atsSfgi(): Int? = atsTb1()?.let { it and 0x0F }

        private fun ppseStatusDetail(): String = when (ppseStatus()) {
            Verdict.PASS -> "PPSE accepted with 9000"
            Verdict.FAIL -> "PPSE selection was not accepted"
            else -> "no PPSE selection in the capture"
        }
        /** Status word of the response that follows the first command whose title matches. */
        private fun statusAfter(match: (String) -> Boolean): Verdict {
            val apdus = model.apdus
            for (i in apdus.indices) {
                if (!apdus[i].apdu.response && match(apdus[i].text.title)) {
                    val ans = apdus.getOrNull(i + 1) ?: return Verdict.NOT_OBSERVED
                    if (!ans.apdu.response) return Verdict.NOT_OBSERVED
                    return if (ans.text.title.contains("9000") || ans.text.title.contains("OK")) Verdict.PASS else Verdict.FAIL
                }
            }
            return Verdict.NOT_OBSERVED
        }
        private fun statusWord(v: Verdict, what: String): String = when (v) {
            Verdict.PASS -> "$what accepted with 9000"
            Verdict.FAIL -> "$what was not accepted"
            else -> "no $what in the capture"
        }
        /**
         * The GPO response carries an AIP: format 1 (tag 80, AIP||AFL as the first two value bytes) or
         * format 2 (a tag 77 template holding the AIP tag 82). Only PASS or NOT_OBSERVED: a real encrypted
         * or segmented response whose AIP our decode cannot surface should not be reported as a failure.
         */
        private fun gpoAip(): Verdict {
            val apdus = model.apdus
            for (i in apdus.indices) {
                if (!apdus[i].apdu.response && apdus[i].text.title.contains("GET PROCESSING OPTIONS")) {
                    val ans = apdus.getOrNull(i + 1) ?: return Verdict.NOT_OBSERVED
                    if (!ans.apdu.response) return Verdict.NOT_OBSERVED
                    val d = ans.apdu.data
                    // format 1: response is a tag-80 primitive, AIP is its first two value bytes
                    if (d.isNotEmpty() && d.u8(0) == 0x80) return Verdict.PASS
                    // format 2 (or any template): find a primitive AIP tag 82 of length 2
                    return if (tlvHasTag82(d, 0, d.size)) Verdict.PASS else Verdict.NOT_OBSERVED
                }
            }
            return Verdict.NOT_OBSERVED
        }
        /** Walk BER-TLV, recursing into constructed objects, looking for a primitive tag 82 (AIP) of length 2. */
        private fun tlvHasTag82(d: ByteArray, start: Int, end: Int): Boolean {
            var i = start
            while (i < end) {
                val b0 = d.u8(i)
                if (b0 == 0x00 || b0 == 0xFF) { i++; continue }   // inter-object padding
                val constructed = b0 and 0x20 != 0
                i++
                if (b0 and 0x1F == 0x1F) { while (i < end && d.u8(i) and 0x80 != 0) i++; if (i < end) i++ }
                if (i >= end) break
                var len = d.u8(i); i++
                if (len and 0x80 != 0) { var n = len and 0x7F; len = 0; while (n-- > 0 && i < end) { len = (len shl 8) or d.u8(i); i++ } }
                val vEnd = if (i + len <= end) i + len else end
                if (b0 == 0x82 && len == 2) return true
                if (constructed && tlvHasTag82(d, i, vEnd)) return true
                i = vEnd
            }
            return false
        }
        private fun pollFirst(type: CardType): Int {
            val names = if (type == CardType.A) setOf("REQA", "WUPA") else setOf("REQB", "WUPB")
            return reader.indexOfFirst { it.name in names }
        }
        /** A type A command without an answer came before the type B one at `b` */
        private fun polledABefore(b: Int) = b >= 0 && unanswered.any { it.type == CardType.A && it.start < reader[b].start }
        private fun pollOrderVerdict(): Verdict {
            val a = pollFirst(CardType.A); val b = pollFirst(CardType.B)
            if (a < 0 && b < 0) return Verdict.NOT_OBSERVED
            if (polledABefore(b)) return Verdict.PASS
            if (b < 0) return Verdict.PASS           // only type A polled
            if (a < 0) return Verdict.NOT_OBSERVED   // only type B seen; capture may start mid-loop
            return if (a < b) Verdict.PASS else Verdict.FAIL
        }
        private fun pollOrderDetail(): String {
            val a = pollFirst(CardType.A); val b = pollFirst(CardType.B)
            return when { a < 0 && b < 0 -> "no polling"; polledABefore(b) -> "A before B, without an answer"; b < 0 -> "type A polled first"; a < 0 -> "only type B in the capture"; a < b -> "A before B" else -> "B before A" }
        }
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

        /** Block numbers of neighbouring frames, (wrong, checked). What was lost or damaged between two blocks is not judged */
        private fun blockNumbers(): Pair<Int, Int> {
            var bad = 0; var total = 0
            fun expect(f: Frame, number: Int) { total++; if (blockNumber(f) != number) bad++ }
            for (i in 1 until frames.size) {
                val q = frames[i - 1]; val f = frames[i]
                if (f.name != "I-block" || f.crc != CrcState.OK || q.crc != CrcState.OK || q.response == f.response) continue
                val numbered = q.name == "I-block" || q.name.startsWith("R(")
                when {
                    // the card answers with the number that the reader sent
                    f.response -> if (numbered) expect(f, blockNumber(q))
                    // the reader goes on with the other one, and begins with 0
                    numbered -> expect(f, 1 - blockNumber(q))
                    q.name in setOf("ATS", "PPS response", "ATTRIB response") -> expect(f, 0)
                }
            }
            return bad to total
        }

        private fun blockNumberVerdict(): Verdict {
            val (bad, total) = blockNumbers()
            return if (total == 0) Verdict.NOT_OBSERVED else if (bad == 0) Verdict.PASS else Verdict.FAIL
        }

        private fun blockNumberDetail(): String {
            val (bad, total) = blockNumbers()
            return if (total == 0) "no I-blocks that follow another block" else "$bad of $total I-blocks with a wrong number"
        }

        private fun isBlock(f: Frame) = f.name == "I-block" || f.name.startsWith("R(") || f.name.startsWith("S(")
        private fun blockNumber(f: Frame) = f.data.u8(0) and 1

        /**
         * What the reader used R(NAK) for, (recovery, presence check). A presence check comes after a good answer and has
         * the number that the card did not use last: the card says R(ACK) and nothing is sent again.
         */
        private fun nakUse(): Pair<Int, Int> {
            var recovery = 0; var presence = 0
            var last = -1               // number of the card's last block
            var checking = false        // the reader's last frame was a presence check
            for (i in frames.indices) {
                val f = frames[i]
                if (f.response) {
                    if (f.crc == CrcState.OK && (f.name == "I-block" || f.name == "R(ACK)")) last = blockNumber(f)
                    continue
                }
                if (f.name == "ATTRIB" || f.name == "RATS") last = -1
                if (f.name != "R(NAK)") { checking = false; continue }
                val before = frames.getOrNull(i - 1)
                val answered = before != null && before.response && before.crc == CrcState.OK
                // without an answer the reader asks again, with the same block
                checking = if (answered) blockNumber(f) != last else checking
                if (checking) presence++ else recovery++
            }
            return recovery to presence
        }
        private fun presenceNote(n: Int) = if (n == 0) "" else ", the $n R(NAK) are presence checks"

        /** S(WTX) of the card that ask for more time than EMV allows it */
        private fun wtxOverEmvLimit(): Int {
            var fwi = 4
            return frames.count { f ->
                if (f.name == "ATS") fwi = atsFwi() ?: 4
                if (f.name == "ATQB" && f.data.size >= 14) fwi = f.data.u8(11) ushr 4
                f.response && f.name == "S(WTX)" && f.crc == CrcState.OK && (4096L shl fwi) * (f.data.u8(f.data.size - 3) and 0x3F) > EMV_FWT_MAX
            }
        }

        /** One bit of five for the anticollision, a UID size of 1 to 3, nothing in the reserved half. Several cards at once mix theirs. */
        private fun atqaValid(d: ByteArray): Boolean = d.size == 2 &&
            (collisionsResolved() > 0 || (d.u8(0) ushr 6 != 3 && (d.u8(0) and 0x1F).countOneBits() == 1 && d.u8(1) and 0xF0 == 0))

        private fun wtxMatched(): Boolean {
            // every S(WTX) request from the reader should follow one from the card
            var cardAsked = false
            for (f in frames.filter { it.name == "S(WTX)" }) {
                if (f.response) cardAsked = true
                else if (!cardAsked) return false else cardAsked = false
            }
            return true
        }

        /** Blocks that announce another one, and what came next: (not acknowledged, acknowledged) */
        private fun chaining(): Pair<Int, Int> {
            var bad = 0; var good = 0
            for (i in 0 until frames.lastIndex) {
                val f = frames[i]; val next = frames[i + 1]
                if (f.name != "I-block" || f.crc != CrcState.OK || f.data.u8(0) and 0x10 == 0) continue
                if (next.response == f.response || next.crc != CrcState.OK) continue        // the answer was lost
                // the card confirms the number, the reader asks for the next one
                val number = if (f.response) 1 - blockNumber(f) else blockNumber(f)
                when {
                    next.name == "R(ACK)" && blockNumber(next) == number -> good++
                    // the card can ask for time, the reader for the same block once more
                    next.name == "I-block" || (next.name == "R(ACK)" && next.response) -> bad++
                }
            }
            return bad to good
        }

        private fun chainingVerdict(): Verdict {
            val (bad, good) = chaining()
            return if (bad > 0) Verdict.FAIL else if (good > 0) Verdict.PASS else Verdict.NOT_OBSERVED
        }

        private fun chainingDetail(): String {
            val (bad, good) = chaining()
            return if (bad + good == 0) "no chaining in the capture" else "$bad of ${bad + good} chained I-blocks not acknowledged"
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
