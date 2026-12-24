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
 * The HF sniffer of a Proxmark 5: connects over any transport, starts and stops the live capture of the combined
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
    private var sequence = 0L
    private var lost = 0L

    /** Opens the link and asks who is there. */
    suspend fun connect() {
        try {
            transport.open()
            job = scope.launch(start = CoroutineStart.UNDISPATCHED) { receive() }
            // a device that wakes up can miss the first one
            val answer = (1..3).firstNotNullOfOrNull { request(Cmd.CAPABILITIES, 1500) }
                ?: throw LinkException("No answer. Is this a Proxmark 5, and is no other program connected to it?")
            capabilities = Capabilities(answer.data).also {
                if (!it.isPm5) throw LinkException("This is not a Proxmark 5. Its sniffer is needed for live captures")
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

    private suspend fun request(cmd: Int, timeoutMs: Long): Packet? {
        val answer = CompletableDeferred<Packet>()
        waiting = cmd to answer
        transport.write(Packets.command(cmd))
        return withTimeoutOrNull(timeoutMs) { answer.await() }.also { waiting = null }
    }

    suspend fun start(felica: Boolean, listener: CaptureListener) {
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
            transport.write(Packets.command(Cmd.HF_SNIFF_AB, byteArrayOf((Cmd.SNIFF_LIVE or if (felica) Cmd.SNIFF_FELICA else 0).toByte())))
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
        if (sniffing) finish("The connection was lost" + if (error == null) "" else ": $error")
        runCatching { transport.close() }
    }

    private fun handle(p: Packet) {
        waiting?.let { (cmd, answer) -> if (p.command == cmd) answer.complete(p) }
        when (p.command) {
            Cmd.HF_SNIFF_AB_LIVE -> LivePacket.of(p)?.let(::live)
            Cmd.DEBUG_PRINT -> if (p.data.size > 2) listener?.message(plain(p.data.copyOfRange(2, p.data.size).decodeToString()))
            Cmd.HF_SNIFF_AB -> if (_state.value == DeviceState.SNIFFING || _state.value == DeviceState.STOPPING) {
                _state.value = DeviceState.READY
                finish(
                    when {
                        p.status == Cmd.NOT_IMPLEMENTED -> "This firmware does not have the combined sniffer"
                        p.status != Cmd.SUCCESS -> "The sniffer stopped with error ${p.status}"
                        !live -> "This firmware does not send live frames over ${transport.device.kind.label}"
                        else -> null
                    },
                )
            }
        }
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
