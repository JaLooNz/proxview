package proxview.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import proxview.core.device.CaptureListener
import proxview.core.device.Capabilities
import proxview.core.device.Cmd
import proxview.core.device.DeviceState
import proxview.core.device.Packets
import proxview.core.device.SignalState
import proxview.core.device.SnifferClient
import proxview.core.device.Battery
import proxview.core.trace.CardType
import proxview.core.trace.hex
import proxview.core.trace.unhex
import proxview.core.live.CaptureModel
import proxview.core.live.FieldChange
import proxview.core.live.Row
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkException
import proxview.core.transport.LinkKind
import proxview.core.transport.Transport

/** Answers like a PM5: 20 bytes at a time, as over BLE. */
private class FakeDevice(val wire: ByteArray, val caps: ByteArray = resource("capabilities.bin"), val silent: Boolean = false, val combined: Boolean = true) : Transport {
    override val device = DeviceRef(LinkKind.BLE, "x", "x")
    private val out = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = out.consumeAsFlow()
    val commands = ArrayList<Int>()
    var battery: ByteArray? = null

    fun reply(cmd: Int, data: ByteArray = ByteArray(0), status: Int = 0) {
        val n = data.size or 0x8000
        send("PM3b".encodeToByteArray() + byteArrayOf(n.toByte(), (n shr 8).toByte(), status.toByte(), -1, cmd.toByte(), (cmd shr 8).toByte()) + data + "b3".encodeToByteArray())
    }

    fun send(d: ByteArray) = d.toList().chunked(20).forEach { out.trySend(it.toByteArray()) }
    fun drop() = out.close(LinkException("out of range"))

    override suspend fun open() {
        send(byteArrayOf(1, 2, 0x50, 0x4D))         // the end of something older
    }

    override suspend fun write(data: ByteArray) {
        val cmd = data[6].toInt() and 0xFF or (data[7].toInt() and 0xFF shl 8)
        commands += cmd
        if (silent) return
        when (cmd) {
            Cmd.CAPABILITIES -> reply(cmd, caps)
            Cmd.BATTERY -> battery?.let { reply(cmd, it) }
            Cmd.HF_SNIFF_AB -> if (!combined) {
                reply(cmd, status = Cmd.NOT_IMPLEMENTED)
            } else {
                assertEquals(3, data[8].toInt())
                send(wire)
            }
            Cmd.BREAK_LOOP -> reply(Cmd.HF_SNIFF_AB)
        }
    }

    override suspend fun close() {
        out.close()
    }
}

private class Recorder : CaptureListener {
    val model = CaptureModel()
    var bytes = ByteArray(0)
    var signal: SignalState? = null
    var lost = 0L to 0L
    var done = false
    var error: String? = null

    override fun records(records: ByteArray) {
        bytes += records
        model.add(records)
    }
    override fun field(changes: List<FieldChange>) {
        model.addField(changes)
    }
    override fun message(text: String) = model.note(text)
    override fun signal(state: SignalState) {
        signal = state
    }
    override fun lost(frames: Long, packets: Long) {
        lost = lost.first + frames to lost.second + packets
    }
    override fun finished(error: String?) {
        model.finish()
        done = true
        this.error = error
    }
}

class SnifferClientTest {
    private fun run(device: FakeDevice, during: suspend (SnifferClient) -> Unit = { it.stop() }): Recorder = runBlocking {
        val r = Recorder()
        val client = SnifferClient(device, this)
        withTimeout(10_000) {
            client.connect()
            assertEquals(DeviceState.READY, client.state.value)
            client.start(true, r)
            delay(50)
            during(client)
            while (!r.done) delay(5)
            client.close()
        }
        r
    }

    /** The bits of the struct moved over the versions: a Proxmark 3 is not taken for a PM5, an old one has its sniffers */
    @Test
    fun capabilitiesOfOtherFirmware() {
        fun caps(version: Int) = ByteArray(16).also {
            it[0] = version.toByte()
            it[10] = 0x50       // HF sniffer, type A
            it[12] = 0x10       // is_pm5 from version 8, before something else
        }
        Capabilities(caps(6)).let {
            assertEquals(false, it.isPm5)
            assertEquals(listOf(CardType.A), it.types)
        }
        assertTrue(Capabilities(caps(8)).isPm5)
        Capabilities(ByteArray(12).also { it[0] = 4 }).let {
            assertEquals(false, it.isPm5)
            assertTrue(it.hfSniff)
            assertEquals(CardType.entries.toList(), it.types)
        }
    }

    /** A firmware of a PM5 without the combined sniffer: from then on one type at a time */
    @Test
    fun withoutTheCombinedSniffer() = runBlocking {
        val r = Recorder()
        val client = SnifferClient(FakeDevice(ByteArray(0), combined = false), this)
        withTimeout(10_000) {
            client.connect()
            assertEquals(false, client.single)
            client.start(true, r)
            while (!r.done) delay(5)
        }
        assertTrue("one type at a time" in r.error.orEmpty(), r.error)
        assertEquals(false, client.combined)
        assertTrue(client.single)
        assertEquals(DeviceState.READY, client.state.value)
        client.close()
    }

    @Test
    fun capture() {
        val r = run(FakeDevice(resource("session.wire")))
        assertNull(r.error)
        assertContentEquals(resource("session.trace"), r.bytes)
        assertEquals(0L to 0L, r.lost)
        assertTrue(r.signal!!.good)
    }

    /** A packet without records, the changes of the field behind its head. */
    @Test
    fun field() {
        val data = ByteArray(20) + byteArrayOf(0x46, 2, 100, 0, 0, 0, 0x08, 0x82.toByte(), 0, 1, 0, 0, 5, 0, 0)
        val n = data.size or 0x8000
        val packet = "PM3b".encodeToByteArray() + byteArrayOf(n.toByte(), (n shr 8).toByte(), 0, 0, 0x25, 0x14) + data + "b3".encodeToByteArray()
        val r = run(FakeDevice(packet))
        assertNull(r.error)
        assertEquals(listOf(FieldChange(100, true, 520), FieldChange(256, false, 5)), r.model.field)
    }

    @Test
    fun battery() {
        fun of(hex: String) = Battery.of(hex.unhex())
        val rest = "00".repeat(12)
        assertEquals(Battery(82, true, false, false), of("01015200${rest}000264"))
        assertEquals(Battery(100, false, true, false), of("01016400${rest}000364"))
        assertTrue(of("01010900${rest}000064")!!.low)
        // no module, no gauge, too short
        assertNull(of("00005200${rest}000264"))
        assertNull(of("01005200${rest}000264"))
        assertNull(of("0101"))

        val d = FakeDevice(resource("session.wire"))
        var before: Battery? = null
        var during: Battery? = Battery(1, false, false, false)
        runBlocking {
            val c = SnifferClient(d, this)
            c.connect()
            assertNull(c.battery())                 // a firmware that does not know it
            d.battery = "01015200${rest}000264".unhex()
            before = c.battery()
            val r = Recorder()
            c.start(true, r)
            val sent = d.commands.size
            during = c.battery()
            // it would end the capture
            assertEquals(sent, d.commands.size)
            delay(50)
            c.stop()
            while (!r.done) delay(5)
            assertContentEquals(resource("session.trace"), r.bytes)
            c.close()
        }
        assertEquals(82, before?.percent)
        assertNull(during)
    }

    @Test
    fun pollingIsCounted() {
        val r = run(FakeDevice(resource("polling.wire")))
        val rows = r.model.rows
        assertEquals(90, (rows[0] as Row.PollRow).count, rows.joinToString { if (it is Row.PollRow) "${it.count}" else if (it is Row.NoteRow) it.text else (it as Row.FrameRow).frame.name })
        assertEquals(listOf("REQA", "ATQA", "REQB", "ATQB"), rows.drop(1).map { (it as Row.FrameRow).frame.name })
        assertTrue(r.signal!!.tooStrong)
        assertTrue(r.signal!!.weakA)
    }

    @Test
    fun missingPacketIsTold() {
        val w = resource("session.wire")
        fun size(at: Int) = (w[at + 4].toInt() and 0xFF or (w[at + 5].toInt() and 0x7F shl 8)) + 12
        val a = size(0)
        val r = run(FakeDevice(w.copyOfRange(0, a) + w.copyOfRange(a + size(a), w.size)))
        assertEquals(1L, r.lost.second)
    }

    @Test
    fun damagedBytesAreSkipped() {
        val r = run(FakeDevice(byteArrayOf(9, 9, 0x50) + "PM3b".encodeToByteArray() + byteArrayOf(-1, -1, 0, 0) + resource("session.wire")))
        assertContentEquals(resource("session.trace"), r.bytes)
    }

    @Test
    fun linkBreaks() {
        val d = FakeDevice(resource("session.wire"))
        val r = run(d) { d.drop() }
        assertTrue("out of range" in r.error!!)
        assertContentEquals(resource("session.trace"), r.bytes)
    }

    @Test
    fun firmwareWithoutLiveFrames() {
        assertTrue("does not send live frames" in run(FakeDevice(ByteArray(0))).error!!)
    }

    /** A Proxmark 3: it answers with its trace, in parts of 620 bytes. */
    private class OldDevice(val trace: ByteArray, val alone: Boolean = false, val lose: Int = 0) : Transport {
        override val device = DeviceRef(LinkKind.USB, "x", "x")
        private val out = Channel<ByteArray>(Channel.UNLIMITED)
        override val incoming: Flow<ByteArray> = out.consumeAsFlow()
        var sniff: ByteArray? = null
        var downloads = 0

        private fun reply(cmd: Int, d: ByteArray = ByteArray(0)) {
            val n = d.size or 0x8000
            out.trySend("PM3b".encodeToByteArray() + byteArrayOf(n.toByte(), (n shr 8).toByte(), 0, -1, cmd.toByte(), (cmd shr 8).toByte()) + d + "b3".encodeToByteArray())
        }

        private fun le(v: Int) = ByteArray(4) { (v shr 8 * it).toByte() }
        override suspend fun open() {}
        override suspend fun close() { out.close() }
        override suspend fun write(data: ByteArray) {
            val cmd = data[6].toInt() and 0xFF or (data[7].toInt() and 0xFF shl 8)
            when (cmd) {
                Cmd.CAPABILITIES -> reply(cmd, resource("capabilities.bin").also { it[12] = 0 })
                Cmd.HF_SNIFF_A, Cmd.HF_SNIFF_B, Cmd.HF_SNIFF_FELICA -> {
                    sniff = data.copyOfRange(4, data.size - 2)
                    if (alone) reply(cmd)
                }
                Cmd.BREAK_LOOP -> reply(sniff!!.let { it[2].toInt() and 0xFF or (it[3].toInt() shl 8) })
                Cmd.DOWNLOAD -> {
                    assertEquals(8 + 8 + 2, data.size)
                    val n = (0..3).sumOf { (data[12 + it].toInt() and 0xFF) shl 8 * it }
                    downloads++
                    // the memory goes on behind the trace
                    for (at in 0 until n step 620) if (at == 0 || downloads > lose + 1) {
                        reply(Cmd.DOWNLOADED, le(at) + ByteArray(minOf(620, n - at)) { trace.getOrElse(at + it) { 0x55 } })
                    }
                    reply(cmd, le(n) + le(trace.size))
                }
            }
        }
    }

    private fun old(d: OldDevice, type: CardType, stop: Boolean = true): Recorder = runBlocking {
        val r = Recorder()
        val c = SnifferClient(d, this)
        withTimeout(20_000) {
            c.connect()
            assertTrue(c.single)
            c.start(true, r, type)
            if (stop) c.stop()
            while (!r.done) delay(5)
            assertEquals(DeviceState.READY, c.state.value)
            c.close()
        }
        r
    }

    @Test
    fun oneTypeOnOlderHardware() {
        val trace = resource("session.trace")
        val a = OldDevice(trace)
        val r = old(a, CardType.A)
        assertNull(r.error)
        assertContentEquals(trace, r.bytes)
        assertEquals("0180830300", a.sniff!!.hex(""))
        val b = OldDevice(ByteArray(0))
        assertEquals(0, old(b, CardType.B).model.frames)
        assertEquals("00808203", b.sniff!!.hex(""))
        val f = OldDevice(trace, alone = true)
        val rf = old(f, CardType.F, stop = false)
        assertEquals("0480A10300000000", f.sniff!!.hex(""))
        assertContentEquals(trace, rf.bytes)
        assertTrue(rf.model.rows.any { it is Row.NoteRow && "by itself" in it.text })
        // a part gets lost: once it asks again, twice it says so
        assertContentEquals(trace, old(OldDevice(trace, lose = 1), CardType.A).bytes)
        val bad = old(OldDevice(trace, lose = 2), CardType.A)
        assertEquals(0, bad.bytes.size)
        assertTrue("as a whole" in bad.error!!)
    }

    @Test
    fun otherDevices() {
        // none with an HF sniffer
        val none = resource("capabilities.bin").also { for (i in 10..12) it[i] = 0 }
        assertFailsWith<LinkException> { run(FakeDevice(ByteArray(0), none)) }
        assertFailsWith<LinkException> { run(FakeDevice(ByteArray(0), silent = true)) }
    }

    @Test
    fun commandFormat() {
        // `hw ping` without data, from the desktop client's sources
        assertContentEquals(byteArrayOf(0x50, 0x4D, 0x33, 0x61, 0, 0x80.toByte(), 9, 1), Packets.command(Cmd.PING).copyOf(8))
    }
}
