package proxview.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import proxview.core.conformance.Actor
import proxview.core.conformance.Conformance
import proxview.core.conformance.Suite
import proxview.core.conformance.TestResult
import proxview.core.conformance.Verdict
import proxview.core.live.CaptureModel
import proxview.core.live.FieldChange
import proxview.core.log.FieldFile
import proxview.core.trace.Crc
import proxview.core.trace.unhex

/**
 * The card sends what no card may send, the reader has to take it without harm. Every case has a reader that does it right and
 * one that does it wrong, so that none of them can only pass. The traces are made here, in the format of the device.
 */
class ReaderExceptionsTest {
    private class Tape(val typeB: Boolean = false) {
        var out = ByteArray(0)
        var t = 0L

        fun frame(response: Boolean, d: ByteArray, gap: Long, short: Boolean = false, badParity: Boolean = false) {
            t += gap
            val duration = if (short) 1000 else minOf(0xFFFF, (if (typeB) d.size * 10 + 22 else d.size * 9 + 1) * 128)
            val n = d.size or if (response) 0x8000 else 0
            out += byteArrayOf(t.toByte(), (t shr 8).toByte(), (t shr 16).toByte(), (t shr 24).toByte(), duration.toByte(), (duration shr 8).toByte(), n.toByte(), (n shr 8).toByte())
            out += d
            val parity = ByteArray((d.size - 1) / 8 + 1) { b ->
                (0..7).sumOf { i -> if (b * 8 + i < d.size && d[b * 8 + i].countOneBits() % 2 == 0) 0x80 shr i else 0 }.toByte()
            }
            if (badParity) parity[0] = (parity[0].toInt() xor 0x80).toByte()
            out += parity
            t += duration
        }

        private fun crc(d: ByteArray, wrong: Boolean = false): ByteArray {
            val c = (if (typeB) Crc.B else Crc.A).of(d) xor if (wrong) 1 else 0
            return d + byteArrayOf((c shr 8).toByte(), c.toByte())
        }

        fun reader(hex: String, gap: Long = 9000) = frame(false, crc(hex.unhex()), gap)
        fun card(hex: String, badCrc: Boolean = false, badParity: Boolean = false) = frame(true, crc(hex.unhex(), badCrc), 1300, badParity = badParity)
        fun readerRaw(hex: String, gap: Long = 9000) = frame(false, hex.unhex(), gap)
        fun cardRaw(hex: String) = frame(true, hex.unhex(), 1172)
        fun poll(gap: Long = 80_000) = frame(false, byteArrayOf(0x52), gap, short = true)
    }

    private fun results(t: Tape, field: List<FieldChange> = emptyList()): List<TestResult> {
        val m = CaptureModel()
        m.loadField(field)
        m.add(t.out)
        m.finish()
        return Conformance.evaluate(m)
    }

    private fun Tape.gives(id: String, field: List<FieldChange> = emptyList()): Verdict? = results(this, field).firstOrNull { it.id == id }?.verdict

    private fun polled() = Tape().apply {
        poll(0)
        cardRaw("0400")
        readerRaw("9320")
    }

    private fun selected() = polled().apply {
        cardRaw("1122334444")
        reader("93701122334444")
    }

    /** FSDI 2: the reader takes 32 bytes */
    private fun active(rats: String = "E020") = selected().apply {
        card("20")
        reader(rats)
        card("0578807002")
    }

    private fun asked() = active().apply { reader("0200B0000000", 90_000) }

    private val zeros = { n: Int -> "00".repeat(n) }

    /** `bad` is the wrong answer to the block of the reader */
    private fun block(id: String, bad: Tape.() -> Unit) {
        assertEquals(Verdict.PASS, asked().apply { bad(); reader("B2"); card("029000"); reader("0300B0000100") }.gives(id), "R(NAK)")
        assertEquals(Verdict.PASS, asked().apply { bad(); reader("0200B0000000") }.gives(id), "the same block again")
        assertEquals(Verdict.PASS, asked().apply { bad(); reader("C2") }.gives(id), "DESELECT")
        assertEquals(Verdict.PASS, asked().apply { bad(); poll(); poll() }.gives(id), "polls without an answer")
        assertEquals(Verdict.FAIL, asked().apply { bad(); reader("0300B0000100") }.gives(id), "the next command")
        assertEquals(Verdict.NOT_OBSERVED, asked().apply { bad() }.gives(id), "the end of the capture")
    }

    @Test
    fun wrongUid() {
        for (uid in listOf("1122334445", "11223344441122", "112233444566")) {
            val again = uid.padEnd(10, '0').take(10)
            assertEquals(Verdict.PASS, polled().apply { cardRaw(uid); poll(); cardRaw("0400") }.gives("EXC-PCD-UID"), uid)
            assertEquals(Verdict.FAIL, polled().apply { cardRaw(uid); reader("9370$again") }.gives("EXC-PCD-UID"), uid)
        }
    }

    @Test
    fun whatTheSnifferMisreadIsNoFaultOfTheReader() {
        // one byte more behind a good answer, and an answer that is cut off
        assertEquals(null, polled().apply { cardRaw("112233444401"); reader("93701122334444") }.gives("EXC-PCD-UID"))
        assertEquals(Verdict.NOT_OBSERVED, polled().apply { cardRaw("112233"); reader("93701122334444") }.gives("EXC-PCD-UID"))
        val good = "029000".unhex().let { d -> Crc.A.of(d).let { c -> d + byteArrayOf((c shr 8).toByte(), c.toByte(), 1) } }
        assertEquals(null, asked().apply { frame(true, good, 1300); reader("0300B0000100") }.gives("EXC-PCD-CRC"))
    }

    @Test
    fun cardsThatAreTakenApartAreNoException() {
        val more = polled().apply { cardRaw("1122334445"); readerRaw("9340112233"); cardRaw("4444"); reader("93701122334444") }
        assertEquals(null, more.gives("EXC-PCD-UID"))
        assertEquals(null, polled().apply { cardRaw("1122334445"); reader("93701122334444") }.gives("EXC-PCD-UID"))
    }

    @Test
    fun wrongSak() {
        assertEquals(Verdict.PASS, selected().apply { card("2000000000"); poll(); cardRaw("0400") }.gives("EXC-PCD-SAK"))
        assertEquals(Verdict.PASS, selected().apply { card("2000000000"); reader("93701122334444") }.gives("EXC-PCD-SAK"))
        assertEquals(Verdict.FAIL, selected().apply { card("2000000000"); reader("E020") }.gives("EXC-PCD-SAK"))
        assertEquals(Verdict.FAIL, selected().apply { card("0400000000"); readerRaw("9520") }.gives("EXC-PCD-SAK"))
    }

    @Test
    fun fourthLevel() {
        fun levels() = polled().apply {
            cardRaw("8811223399"); reader("93708811223399"); card("04")
            readerRaw("9520"); cardRaw("88112233" + "88"); reader("95708811223388"); card("04")
            readerRaw("9720"); cardRaw("1122334444"); reader("97701122334444")
        }
        assertEquals(null, levels().apply { card("20"); reader("E020") }.gives("EXC-PCD-CASCADE"))
        assertEquals(Verdict.PASS, levels().apply { card("04"); reader("5000") }.gives("EXC-PCD-CASCADE"))
        assertEquals(Verdict.FAIL, levels().apply { card("04"); readerRaw("9920") }.gives("EXC-PCD-CASCADE"))
        assertEquals(Verdict.FAIL, levels().apply { card("04"); reader("E020") }.gives("EXC-PCD-CASCADE"))
    }

    @Test
    fun wrongAts() {
        // the length says more, less, nothing, or it is longer than the 32 bytes of the reader
        for (ats in listOf("FF78807002", "0278807002", "0078807002", "2878807002" + zeros(35))) {
            fun t() = selected().apply { card("20"); reader("E020"); card(ats) }
            assertEquals(Verdict.PASS, t().apply { reader("E020") }.gives("EXC-PCD-ATS"), ats)
            assertEquals(Verdict.PASS, t().apply { reader("C2") }.gives("EXC-PCD-ATS"), ats)
            assertEquals(Verdict.FAIL, t().apply { reader("0200B0000000", 90_000) }.gives("EXC-PCD-ATS"), ats)
            assertEquals(Verdict.FAIL, t().apply { reader("D01100", 90_000) }.gives("EXC-PCD-ATS"), ats)
        }
    }

    @Test
    fun wrongAtqb() {
        fun t(atqb: String) = Tape(typeB = true).apply { reader("050000", 0); card(atqb) }
        val long = "50112233440000000000" + "8141" + zeros(20)
        assertEquals(Verdict.PASS, t(long).apply { reader("050000", 80_000); card("501122334400000000008141") }.gives("EXC-PCD-ATQB"))
        assertEquals(Verdict.FAIL, t(long).apply { reader("1D1122334400080100") }.gives("EXC-PCD-ATQB"))
        assertEquals(Verdict.FAIL, t("5011223344").apply { reader("1D1122334400080100") }.gives("EXC-PCD-ATQB"))
        assertEquals(null, t("501122334400000000008141").apply { reader("1D1122334400080100") }.gives("EXC-PCD-ATQB"))
    }

    @Test
    fun tooLongBlock() = block("EXC-PCD-OVERLONG") { card("02" + zeros(38) + "9000") }

    @Test
    fun blockAtTheLimitIsNoException() {
        // 32 bytes with PCB and CRC
        assertEquals(null, asked().apply { card("02" + zeros(27) + "9000"); reader("0300B0000100") }.gives("EXC-PCD-OVERLONG"))
        assertEquals(Verdict.FAIL, asked().apply { card("02" + zeros(28) + "9000"); reader("0300B0000100") }.gives("EXC-PCD-OVERLONG"))
    }

    @Test
    fun blockThatTheSnifferCutsAtItsLimit() {
        // the reader takes 256 bytes, of a longer frame the sniffer has the first 256
        fun t(n: Int) = active("E080").apply { reader("0200B0000000", 90_000); frame(true, ("02" + "55".repeat(n - 1)).unhex(), 1300) }
        assertEquals(Verdict.PASS, t(256).apply { reader("B2") }.gives("EXC-PCD-OVERLONG"))
        assertEquals(Verdict.FAIL, t(256).apply { reader("0300B0000100") }.gives("EXC-PCD-OVERLONG"))
        assertEquals(null, t(255).apply { reader("B2") }.gives("EXC-PCD-OVERLONG"))
        assertEquals(Verdict.PASS, t(255).apply { reader("B2") }.gives("EXC-PCD-CRC"))
    }

    @Test
    fun blocksThatACardMayNotSend() {
        block("EXC-PCD-PCB") { card("409000") }      // reserved
        block("EXC-PCD-PCB") { card("B2") }          // R(NAK)
        block("EXC-PCD-PCB") { card("C2") }          // DESELECT without being asked
    }

    @Test
    fun wrongChecksum() {
        block("EXC-PCD-CRC") { card("0211229000", badCrc = true) }
        // with wrong parity as well it can be the sniffer that did not get it
        assertEquals(null, asked().apply { card("0211229000", badCrc = true, badParity = true); reader("0300B0000100") }.gives("EXC-PCD-CRC"))
    }

    @Test
    fun wrongChecksumOfTypeBProvesNothingIfTheReaderGoesOn() {
        fun t() = Tape(typeB = true).apply {
            reader("050000", 0); card("501122334400000000008141"); reader("1D1122334400080100"); card("00")
            reader("0200B0000000"); card("0211229000", badCrc = true)
        }
        assertEquals(Verdict.PASS, t().apply { reader("B2") }.gives("EXC-PCD-CRC"))
        assertEquals(Verdict.NOT_OBSERVED, t().apply { reader("0300B0000100") }.gives("EXC-PCD-CRC"))
    }

    @Test
    fun wrongBlockNumber() = block("EXC-PCD-BLOCKNUM") { card("039000") }

    @Test
    fun wrongWaitingTime() {
        for (m in listOf("00", "3C", "3F")) {
            assertEquals(Verdict.PASS, asked().apply { card("F2$m"); reader("B2") }.gives("EXC-PCD-WTXM"), m)
            assertEquals(Verdict.FAIL, asked().apply { card("F2$m"); reader("F2$m") }.gives("EXC-PCD-WTXM"), m)
        }
        assertEquals(null, asked().apply { card("F23B"); reader("F23B"); card("029000") }.gives("EXC-PCD-WTXM"))
    }

    private val ms = 13_560L

    /** FWI 7, 38.7 ms. `late` from the end of the command */
    private fun late(late: Long, bad: String = "029000", ask: Tape.() -> Unit = {}) = active().apply {
        reader("0200B0000000", 90_000)
        ask()
        val d = bad.unhex()
        frame(true, d + Crc.A.of(d).let { c -> byteArrayOf((c shr 8).toByte(), c.toByte()) }, late)
    }

    @Test
    fun answerAfterTheWaitingTime() {
        val id = "EXC-PCD-FWT"
        assertEquals(Verdict.FAIL, late(80 * ms).apply { reader("0300B0000100") }.gives(id), "the next command")
        assertEquals(Verdict.FAIL, late(80 * ms, "129000").apply { reader("A3") }.gives(id), "R(ACK)")
        assertEquals(Verdict.PASS, late(80 * ms).apply { reader("B2") }.gives(id), "R(NAK)")
        assertEquals(Verdict.PASS, late(80 * ms).apply { reader("C2") }.gives(id), "DESELECT")
        assertEquals(Verdict.PASS, late(80 * ms).apply { poll(); poll() }.gives(id), "polls")
        assertEquals(Verdict.NOT_OBSERVED, late(80 * ms).gives(id), "the end of the capture")
        // in time, or so little over that EMV lets a reader wait for it
        assertEquals(null, late(38 * ms).apply { reader("0300B0000100") }.gives(id))
        assertEquals(null, late(60 * ms).apply { reader("0300B0000100") }.gives(id))
    }

    @Test
    fun aGrantedExtensionIsNoLateAnswer() {
        fun t(times: String) = late(150 * ms) { card("F2$times"); reader("F2$times") }.apply { reader("0300B0000100") }
        assertEquals(null, t("04").gives("EXC-PCD-FWT"))
        assertEquals(Verdict.FAIL, t("02").gives("EXC-PCD-FWT"))
    }

    @Test
    fun noAnswerAtAll() {
        val id = "EXC-PCD-FWT"
        fun mute() = active().apply { reader("0200B0000000", 90_000) }
        assertEquals(Verdict.PASS, mute().apply { reader("B2", 45 * ms) }.gives(id), "R(NAK)")
        assertEquals(Verdict.PASS, mute().apply { reader("0200B0000000", 45 * ms) }.gives(id), "the same again")
        assertEquals(Verdict.PASS, mute().apply { poll(45 * ms); poll() }.gives(id), "polls")
        // the sniffer lost the answer
        assertEquals(null, mute().apply { reader("0300B0000100") }.gives(id))
        assertEquals(null, mute().apply { reader("0300B0000100", 300 * ms) }.gives(id))
        assertEquals(null, mute().gives(id))
        val on = listOf(FieldChange(0, true, 500))
        val t = mute()
        assertEquals(Verdict.PASS, mute().gives(id, on + FieldChange(t.t + 50 * ms, false, 5)), "field off")
        val hangs = mute().run { results(this, on + FieldChange(t.t + 6000 * ms, false, 5)) }
        assertEquals(Verdict.FAIL, hangs.first { it.id == "EXC-PCD-ALIVE" }.verdict)
    }

    @Test
    fun theWaitingTimeOfTypeB() {
        fun t(late: Long) = Tape(typeB = true).apply {
            reader("050000", 0); card("501122334400000000008171"); reader("1D1122334400080100"); card("00")
            reader("0200B0000000")
            val d = "029000".unhex()
            frame(true, d + Crc.B.of(d).let { c -> byteArrayOf((c shr 8).toByte(), c.toByte()) }, late)
            reader("0300B0000100")
        }
        assertEquals(null, t(38 * ms).gives("EXC-PCD-FWT"))
        assertEquals(Verdict.FAIL, t(80 * ms).gives("EXC-PCD-FWT"))
    }

    /** The answer in chained blocks of 28 bytes, `n` of them, and the status */
    private fun chained(n: Int, command: String = "00B0000000") = active().apply {
        reader("02$command", 90_000)
        var k = 0
        repeat(n) {
            card((if (k == 0) "12" else "13") + "55".repeat(28))
            k = 1 - k
            reader(if (k == 0) "A2" else "A3")
        }
        card((if (k == 0) "02" else "03") + "9000")
    }

    @Test
    fun endlessChain() {
        assertEquals(null, chained(9).apply { reader("0200B0000100") }.gives("EXC-PCD-CHAIN"))          // 254 bytes
        assertEquals(Verdict.FAIL, chained(10).apply { reader("0300B0000100") }.gives("EXC-PCD-CHAIN"))   // 282
        assertEquals(Verdict.PASS, chained(10).apply { reader("C2") }.gives("EXC-PCD-CHAIN"))
        // with extended length it may be that long
        assertEquals(null, chained(10, "00B0000000" + "0400").apply { reader("0300B0000100") }.gives("EXC-PCD-CHAIN"))
    }

    // ---- crash and overflow ----

    @Test
    fun nothingAfterwardsIsNotAPass() {
        val t = asked().apply { card("409000") }
        assertEquals(Verdict.NOT_OBSERVED, t.gives("EXC-PCD-ALIVE"))
        assertEquals(Verdict.NOT_OBSERVED, t.gives("EXC-PCD-SOUND"))
        assertEquals(Verdict.PASS, asked().apply { card("409000"); reader("C2") }.gives("EXC-PCD-ALIVE"))
    }

    @Test
    fun hangWithTheFieldOnFails() {
        val on = FieldChange(0, true, 500)
        fun off(t: Tape, ms: Long) = listOf(on, FieldChange(t.t + ms * 13_560, false, 5))
        val t = asked().apply { card("409000") }
        assertEquals(Verdict.PASS, t.gives("EXC-PCD-ALIVE", off(t, 20)))
        assertEquals(Verdict.FAIL, t.gives("EXC-PCD-ALIVE", off(t, 6000)))
        // without the field a long pause can be a reader that waits for its user
        assertEquals(Verdict.PASS, asked().apply { card("409000"); poll(6000L * 13_560); cardRaw("0400") }.gives("EXC-PCD-ALIVE"))
    }

    @Test
    fun damagedFramesOfTheReaderFail() {
        assertEquals(Verdict.PASS, asked().apply { card("409000"); reader("B2") }.gives("EXC-PCD-SOUND"))
        // what it sends then is not what it means to send
        assertEquals(Verdict.FAIL, asked().apply { card("409000"); readerRaw("0200B00000001234") }.gives("EXC-PCD-SOUND"))
        // the card takes 256 bytes
        assertEquals(Verdict.FAIL, asked().apply { card("409000"); reader("02" + zeros(300)) }.gives("EXC-PCD-SOUND"))
    }

    @Test
    fun reservedValuesOfTheAtsAndLengthsOfObjectsAreWatchedToo() {
        // FWI and SFGI 15, FSCI 15
        val ats = selected().apply { card("20"); reader("E080"); card("057F80FF02") }
        assertEquals(Verdict.NOT_OBSERVED, ats.gives("EXC-PCD-ALIVE"))
        assertEquals(Verdict.PASS, ats.apply { reader("0200B0000000", 90_000) }.gives("EXC-PCD-ALIVE"))
        // the PPSE, its answer says 254 bytes and has 2
        val tlv = active("E080").apply { reader("0200A404000E325041592E5359532E444446303100", 90_000); card("026FFE84009000") }
        assertEquals(Verdict.NOT_OBSERVED, tlv.gives("EXC-PCD-ALIVE"))
        assertEquals(Verdict.PASS, tlv.apply { reader("C2") }.gives("EXC-PCD-ALIVE"))
    }

    @Test
    fun allAreTestsOfTheReader() {
        val r = results(asked().apply { card("409000"); reader("C2") }).filter { it.id.startsWith("EXC-PCD-") }
        assertEquals(setOf("EXC-PCD-PCB", "EXC-PCD-ALIVE", "EXC-PCD-SOUND"), r.map { it.id }.toSet())
        assertTrue(r.all { it.actor == Actor.PCD && it.suite == Suite.EXCEPTION && it.reference.isNotEmpty() })
    }

    @Test
    fun ordinaryCapturesHaveNone() {
        for (name in listOf("hf_14a_ictel_info", "hf_14a_mfuc", "hf_14b_cryptorf_select", "hf_14b_xerox_info", "hf_iclass_sniff", "hf_mfp_mad_sl3", "hf_seos_sniff_fc54_cn64001", "hf_visa_apple_transit_bypass").map { "recorded/$it" } + listOf("emv", "collide")) {
            val m = CaptureModel()
            m.add(resource("$name.trace"))
            m.finish()
            assertEquals(emptyList(), Conformance.evaluate(m).filter { it.id.startsWith("EXC-PCD-") }.map { "$name ${it.id} ${it.verdict} ${it.detail}" })
        }
    }

    /** That card leaves two commands without an answer, and the reader polls anew each time */
    @Test
    fun aRealCardThatDoesNotAnswer() {
        val m = CaptureModel()
        m.add(resource("recorded/hf_mfdes_sniff.trace"))
        m.finish()
        assertEquals(Verdict.PASS, Conformance.evaluate(m).first { it.id == "EXC-PCD-FWT" }.verdict)
    }

    /** The same faulty card, through the simulated sniffer, with a reader that refuses its answers and one that goes on */
    @Test
    fun recordingsOfTheSimulation() {
        fun of(name: String) = CaptureModel().run {
            loadField(FieldFile.read(resource("$name.field")))
            add(resource("$name.trace"))
            finish()
            Conformance.evaluate(this).filter { it.id.startsWith("EXC-PCD-") }.associate { it.id to it.verdict }
        }
        val watched = setOf("EXC-PCD-ALIVE", "EXC-PCD-SOUND")
        val sound = of("reader_sound")
        assertEquals(14, sound.size)
        assertEquals(setOf(Verdict.PASS), sound.values.toSet())
        // it goes on, but it neither hangs nor sends rubbish
        val careless = of("reader_careless")
        assertEquals(sound.keys, careless.keys)
        for ((id, v) in careless) assertEquals(if (id in watched) Verdict.PASS else Verdict.FAIL, v, id)
    }

    /** What `hf 14a faultsim` and `hf 14b faultsim` of the firmware answer, each fault twice, from the test of its code on a PC */
    @Test
    fun theFaultyCardOfTheFirmware() {
        fun of(name: String) = CaptureModel().run {
            add(resource("faultcard_$name.trace"))
            finish()
            Conformance.evaluate(this).filter { it.id.startsWith("EXC-PCD-") }.associateBy { it.id }
        }
        val a = mapOf("UID" to 6, "SAK" to 2, "CASCADE" to 2, "ATS" to 4)
        val b = mapOf("ATQB" to 4)
        val blocks = mapOf("OVERLONG" to 2, "PCB" to 6, "CRC" to 2, "BLOCKNUM" to 2, "WTXM" to 4, "CHAIN" to 2)
        for ((type, own) in listOf("a" to a, "b" to b)) for (sound in listOf(true, false)) {
            val r = of("${type}_${if (sound) "sound" else "careless"}")
            for ((id, n) in own + blocks) {
                val case = r.getValue("EXC-PCD-$id")
                assertTrue(case.detail.startsWith("$n sent"), "$type $sound $id ${case.detail}")
                // type B has no parity, a wrong checksum that was used can be a misread
                val used = if (type == "b" && id == "CRC") Verdict.NOT_OBSERVED else Verdict.FAIL
                assertEquals(if (sound) Verdict.PASS else used, case.verdict, "$type $sound $id ${case.detail}")
            }
            assertEquals(if (sound) Verdict.PASS else Verdict.FAIL, r.getValue("EXC-PCD-FWT").verdict, "$type $sound FWT ${r.getValue("EXC-PCD-FWT").detail}")
            assertEquals(Verdict.PASS, r.getValue("EXC-PCD-SOUND").verdict, "$type $sound ${r.getValue("EXC-PCD-SOUND").detail}")
            assertEquals(Verdict.PASS, r.getValue("EXC-PCD-ALIVE").verdict, "$type $sound ${r.getValue("EXC-PCD-ALIVE").detail}")
        }
    }

    /** Random answers of the card at every step: the evaluation itself must not break either */
    @Test
    fun anyAnswerCanBeGraded() {
        val r = Random(14443)
        val reader = listOf("0200B0000000", "B2", "A2", "C2", "F201", "0300B0000100", "E020", "5000")
        repeat(3000) {
            val t = listOf(polled(), selected(), active(), asked()).random(r)
            repeat(r.nextInt(1, 8)) {
                val d = r.nextBytes(r.nextInt(1, if (r.nextInt(5) == 0) 400 else 12))
                if (r.nextInt(3) == 0) t.frame(true, d, 1300) else t.frame(true, d + Crc.A.of(d).let { c -> byteArrayOf((c shr 8).toByte(), c.toByte()) }, 1300)
                if (r.nextInt(4) > 0) t.reader(reader.random(r))
            }
            val found = results(t)
            assertTrue(found.map { it.id }.let { it.size == it.toSet().size })
        }
    }
}
