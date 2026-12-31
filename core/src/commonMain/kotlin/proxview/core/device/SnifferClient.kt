package proxview.core.device

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import proxview.core.live.FieldChange
import proxview.core.trace.CardType
import proxview.core.trace.u32
import proxview.core.transport.LinkException
import proxview.core.transport.Transport

enum class DeviceState { CONNECTING, READY, SNIFFING, STOPPING, CLOSED }

/** What a running capture tells. Called in the order in which it happens, from the scope of the client */
interface CaptureListener {
    /** Whole trace records */
    fun records(records: ByteArray)

    /** Text of the firmware, the summary at the end for one */
    fun message(text: String)

    fun signal(state: SignalState)

    /** The field of the reader came, went or made a step. After the records from before. Needs a firmware that watches it */
    fun field(changes: List<FieldChange>) {}

    /** Frames the device had no room for, packets that did not arrive, since the last time */
    fun lost(frames: Long, packets: Long)

    /** Null when all went well */
    fun finished(error: String?)
}

/**
 * The HF sniffer of a Proxmark: connects over any transport, starts and stops. With a Proxmark 5 it is the live capture of the combined
 * ISO/IEC 14443 A and B and FeliCa sniffer.
 */
class SnifferClient(private val transport: Transport, private val scope: CoroutineScope) {
    private val reader = PacketReader()
    private val _state = MutableStateFlow(DeviceState.CONNECTING)
    val state: StateFlow<DeviceState> = _state
    var capabilities: Capabilities? = null
        private set

    private var job: Job? = null
    private var waiting: Pair<Int, CompletableDeferred<Packet>>? = null
    private var listener: CaptureListener? = null
    private val signal = SignalMonitor()
    private val sending = Mutex()
    private var live = false
    private var download: Download? = null
    private var fetching: Job? = null
    private var sequence = 0L
    private var lost = 0L

    /** Opens the link and asks who is there. */
    suspend fun connect() {
        try {
            transport.open()
            job = scope.launch(start = CoroutineStart.UNDISPATCHED) { receive() }
            // a device that wakes up can miss the first one
            val answer = (1..3).firstNotNullOfOrNull { request(Cmd.CAPABILITIES, 1500) }
                ?: throw LinkException("No answer. Is this a Proxmark, and is no other program connected to it?")
            capabilities = Capabilities(answer.data).also {
                if (!it.isPm5 && it.types.isEmpty()) throw LinkException("The firmware of this Proxmark has no HF sniffer")
            }
            _state.value = DeviceState.READY
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    /** Null without a battery module. Not while a capture runs: any command ends that, so what it was before counts then */
    suspend fun battery(): Battery? {
        // one at a time, and none behind the start of a capture
        if (waiting != null || !sending.tryLock()) return null
        try {
            if (_state.value != DeviceState.READY) return null
            return request(Cmd.BATTERY, 700)?.takeIf { it.status == Cmd.SUCCESS }?.let { Battery.of(it.data) }
        } finally {
            sending.unlock()
        }
    }

    private suspend fun request(cmd: Int, timeoutMs: Long, data: ByteArray = ByteArray(0)): Packet? {
        val answer = CompletableDeferred<Packet>()
        waiting = cmd to answer
        transport.write(Packets.command(cmd, data))
        return withTimeoutOrNull(timeoutMs) { answer.await() }.also { waiting = null }
    }

    /** False once the firmware said it has no combined sniffer: then one type at a time, as with older hardware */
    var combined = true
        private set

    /** Older hardware: one type at a time, and the frames come at the end, out of the memory of the device */
    val single get() = capabilities?.isPm5 == false || !combined

    /** `type`: for older hardware. `felica`: for the Proxmark 5, besides A and B */
    suspend fun start(felica: Boolean, listener: CaptureListener, type: CardType = CardType.A) {
        // an answer that is on its way comes first
        sending.withLock { }
        check(_state.value == DeviceState.READY) { "not ready" }
        this.listener = listener
        live = false
        sequence = 0
        lost = 0
        signal.reset()
        _state.value = DeviceState.SNIFFING
        try {
            transport.write(
                if (!single) {
                    Packets.command(Cmd.HF_SNIFF_AB, byteArrayOf((Cmd.SNIFF_LIVE or if (felica) Cmd.SNIFF_FELICA else 0).toByte()))
                } else {
                    when (type) {
                        CardType.A -> Packets.command(Cmd.HF_SNIFF_A, ByteArray(1))
                        CardType.B -> Packets.command(Cmd.HF_SNIFF_B)
                        CardType.F -> Packets.command(Cmd.HF_SNIFF_FELICA, ByteArray(4))
                    }
                },
            )
        } catch (e: Throwable) {
            finish("The link broke: ${e.message}")
            throw e
        }
    }

    /** Asks for the end. What the device still has comes first, `finished` tells when it is over */
    suspend fun stop() {
        if (_state.value != DeviceState.SNIFFING) return
        _state.value = DeviceState.STOPPING
        transport.write(Packets.command(Cmd.BREAK_LOOP))
    }

    suspend fun close() {
        val was = _state.value
        _state.value = DeviceState.CLOSED
        if (was == DeviceState.SNIFFING) runCatching { transport.write(Packets.command(Cmd.BREAK_LOOP)) }
        if (was == DeviceState.READY) runCatching { transport.write(Packets.command(Cmd.QUIT_SESSION)) }
        runCatching { transport.close() }
        job?.cancel()
        fetching?.cancel()
        if (was == DeviceState.SNIFFING || was == DeviceState.STOPPING) finish("Disconnected")
    }

    private suspend fun receive() {
        var error: String? = null
        try {
            transport.incoming.collect { for (p in reader.feed(it)) handle(p) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e.message
        }
        if (_state.value == DeviceState.CLOSED) return
        val sniffing = _state.value == DeviceState.SNIFFING || _state.value == DeviceState.STOPPING
        _state.value = DeviceState.CLOSED
        fetching?.cancel()
        if (sniffing) finish("The connection was lost" + if (error == null) "" else ": $error")
        runCatching { transport.close() }
    }

    private fun handle(p: Packet) {
        waiting?.let { (cmd, answer) -> if (p.command == cmd) answer.complete(p) }
        when (p.command) {
            Cmd.HF_SNIFF_A, Cmd.HF_SNIFF_B, Cmd.HF_SNIFF_FELICA -> if (p.status == Cmd.NOT_IMPLEMENTED && _state.value == DeviceState.SNIFFING) {
                _state.value = DeviceState.READY
                val type = when (p.command) { Cmd.HF_SNIFF_A -> "type A"; Cmd.HF_SNIFF_B -> "type B"; else -> "FeliCa" }
                finish("This firmware has no sniffer for $type. Choose another type in Settings")
            } else if (single && fetching == null && (_state.value == DeviceState.SNIFFING || _state.value == DeviceState.STOPPING)) {
                val stopped = _state.value == DeviceState.STOPPING
                _state.value = DeviceState.STOPPING
                fetching = scope.launch { fetch(stopped) }
            }
            Cmd.DOWNLOADED -> download?.let { if (p.data.size > 4) it.put(p.data) }
            Cmd.HF_SNIFF_AB_LIVE -> LivePacket.of(p)?.let(::live)
            Cmd.DEBUG_PRINT -> if (p.data.size > 2) listener?.message(plain(p.data.copyOfRange(2, p.data.size).decodeToString()))
            Cmd.HF_SNIFF_AB -> if (_state.value == DeviceState.SNIFFING || _state.value == DeviceState.STOPPING) {
                _state.value = DeviceState.READY
                // a firmware without the combined sniffer still has those for one type: from now on those
                if (p.status == Cmd.NOT_IMPLEMENTED && capabilities?.types.orEmpty().isNotEmpty()) combined = false
                finish(
                    when {
                        p.status == Cmd.NOT_IMPLEMENTED && !combined -> "This firmware has no combined sniffer. ProxView listens to one type at a time now, choose it in Settings"
                        p.status == Cmd.NOT_IMPLEMENTED -> "This firmware does not have the combined sniffer"
                        p.status != Cmd.SUCCESS -> "The sniffer stopped with error ${p.status}"
                        !live -> "This firmware does not send live frames over ${transport.device.kind.label}"
                        else -> null
                    },
                )
            }
        }
    }

    /** Parts of the trace of an older device, each with its place in front */
    private class Download(size: Int) {
        val bytes = ByteArray(size)
        var got = 0

        fun put(d: ByteArray) {
            val at = d.u32(0)
            val n = d.size - 4
            if (at + n > bytes.size) return
            d.copyInto(bytes, at.toInt(), 4)
            got += n
        }
    }

    private suspend fun fetch(stopped: Boolean) {
        var error: String? = null
        try {
            if (!stopped) listener?.message("The device stopped by itself: its memory is full, or its button was pressed")
            // the answer has the length of the trace, whatever was asked for
            val size = length(1)
            if (size == null) {
                error = "The trace did not come. This needs a current firmware on the device"
            } else if (size > 0) {
                var d: Download? = null
                for (i in 1..2) {
                    d = Download(size)
                    download = d
                    length(size)
                    if (d.got == size) break
                }
                if (d != null && d.got == size) listener?.records(d.bytes) else error = "The trace did not come as a whole"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "The link broke: ${e.message}"
        } finally {
            download = null
            fetching = null
        }
        if (_state.value != DeviceState.STOPPING) return
        _state.value = DeviceState.READY
        finish(error)
    }

    /** Asks for the first `bytes` of the memory. The length of the trace in it, null without an answer */
    private suspend fun length(bytes: Int): Int? {
        val ask = ByteArray(8)
        for (i in 0..3) ask[4 + i] = (bytes shr 8 * i).toByte()
        val d = request(Cmd.DOWNLOAD, 4000L + bytes / 20, ask)?.data ?: return null
        return if (d.size == 8) d.u32(4).takeIf { it < 1 shl 20 }?.toInt() else null
    }

    private fun live(p: LivePacket) {
        if (_state.value != DeviceState.SNIFFING && _state.value != DeviceState.STOPPING) return
        val to = listener ?: return
        live = true
        val packets = (p.sequence - sequence).coerceAtLeast(0)
        val frames = p.lost - lost
        sequence = p.sequence + 1
        lost = p.lost
        if (packets > 0 || frames > 0) to.lost(frames, packets)
        if (p.records.isNotEmpty()) to.records(p.records)
        if (p.field.isNotEmpty()) to.field(p.field)
        signal.update(p)?.let(to::signal)
    }

    private fun finish(error: String?) {
        val to = listener ?: return
        listener = null
        to.finished(error)
    }

    private companion object {
        val ESCAPE = Regex("\u001B\\[[0-9;]*[A-Za-z]")
        fun plain(s: String) = s.replace(ESCAPE, "").trimEnd('\u0000', '\n', '\r')
    }
}
