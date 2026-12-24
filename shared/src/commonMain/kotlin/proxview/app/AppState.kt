package proxview.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import proxview.core.device.CaptureListener
import proxview.core.device.DeviceState
import proxview.core.device.SignalState
import proxview.core.device.SnifferClient
import proxview.core.live.ApduRow
import proxview.core.live.CaptureModel
import proxview.core.live.Row
import proxview.core.live.TimeSpan
import proxview.core.log.CaptureFile
import proxview.core.log.Export
import proxview.core.log.ExportFormat
import proxview.core.log.StoredCapture
import proxview.core.share.OpenShare
import proxview.core.share.SharedFile
import proxview.core.share.Sharer
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider

enum class Tab(val label: String) { FRAMES("Frames"), APDUS("APDUs"), TIMELINE("Timeline"), FILES("Files"), LOG("Log") }

class LogLine(val stamp: String, val text: String, val warning: Boolean)

/**
 * The state behind the user interface, the same on every system. `scope` has to be on the main thread, everything here
 * happens there.
 */
class AppState(val platform: Platform, private val scope: CoroutineScope) : CaptureListener {
    val rows = mutableStateListOf<Row>()
    val apdus = mutableStateListOf<ApduRow>()
    var model by mutableStateOf(CaptureModel(rows, apdus))
        private set

    /** Changes with every frame, for what is drawn from the lists of the model */
    var version by mutableStateOf(0)
        private set
    var title by mutableStateOf("")
        private set
    var tab by mutableStateOf(Tab.FRAMES)

    // ---- device
    var client by mutableStateOf<SnifferClient?>(null)
        private set
    var device by mutableStateOf<DeviceRef?>(null)
        private set
    var deviceState by mutableStateOf(DeviceState.CLOSED)
        private set
    var signal by mutableStateOf(SignalState())
        private set
    var lostFrames by mutableStateOf(0L)
        private set
    var lostPackets by mutableStateOf(0L)
        private set
    var felica by mutableStateOf(platform.setting("felica") != "false")
        private set
    var error by mutableStateOf<String?>(null)
    private var stateJob: Job? = null
    private var file: CaptureFile? = null

    // ---- what is shown
    var selectedFrame by mutableStateOf<Int?>(null)
        private set
    var selectedApdu by mutableStateOf<Int?>(null)
        private set

    /** Counts up when a list has to scroll to its selected row */
    var jump by mutableStateOf(0)
        private set
    var span by mutableStateOf<TimeSpan?>(null)
    var follow by mutableStateOf(true)
    var showCardNumbers by mutableStateOf(false)
        private set

    val files = mutableStateListOf<StoredCapture>()
    val log = mutableStateListOf<LogLine>()
    var openShare by mutableStateOf<OpenShare?>(null)
        private set

    val sniffing get() = deviceState == DeviceState.SNIFFING || deviceState == DeviceState.STOPPING

    init {
        refreshFiles()
    }

    fun launch(block: suspend () -> Unit): Job = scope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e.message ?: e.toString())
        }
    }

    private fun fail(text: String) {
        error = text
        note(text, true)
    }

    private fun note(text: String, warning: Boolean = false) {
        log += LogLine(platform.store.stamp().substringAfter('-'), text, warning)
        if (log.size > 2000) log.removeRange(0, 200)
    }

    // ---------------------------------------------------------------- device

    fun connect(provider: LinkProvider, ref: DeviceRef): Job = launch {
        if (client != null) return@launch
        if (!platform.permit(provider.kind)) {
            fail("${provider.kind.label} needs your permission")
            return@launch
        }
        device = ref
        deviceState = DeviceState.CONNECTING
        val c = try {
            SnifferClient(provider.open(ref), scope)
        } catch (e: Exception) {
            disconnected()
            throw e
        }
        client = c
        stateJob = scope.launch {
            c.state.collect {
                deviceState = it
                if (it == DeviceState.CLOSED) disconnected()
            }
        }
        c.connect()
        note("Connected to ${ref.name} over ${ref.kind.label}")
        if (ref.kind == LinkKind.WIFI) platform.putSetting("wifi", ref.id)
    }

    private fun disconnected() {
        if (client != null || device != null) note("Disconnected")
        client = null
        device = null
        deviceState = DeviceState.CLOSED
        stateJob?.cancel()
    }

    fun disconnect(): Job = launch { client?.close() }

    fun chooseFelica(on: Boolean) {
        felica = on
        platform.putSetting("felica", on.toString())
    }

    fun start(): Job = launch {
        val c = client ?: return@launch
        val name = "hf-${platform.store.stamp()}.trace"
        clear(name)
        file = platform.store.create(name)
        lostFrames = 0
        lostPackets = 0
        signal = SignalState()
        follow = true
        platform.captureRunning(true)
        note("Capture $name started")
        c.start(felica, this)
    }

    fun stop(): Job = launch { client?.stop() }

    override fun records(records: ByteArray) {
        // the file first
        try {
            file?.append(records)
        } catch (e: Exception) {
            file = null
            model.note("The file cannot be written any more: ${e.message}", true)
        }
        model.add(records)
        version++
    }

    override fun message(text: String) = note(text)

    override fun signal(state: SignalState) {
        val before = signal
        signal = state
        fun tell(was: Boolean, now: Boolean, bad: String, good: String) {
            if (was != now) model.note(if (now) bad else good, now)
        }
        tell(before.tooStrong, state.tooStrong, "Signal too strong, answers get lost. Move the antenna away from the reader", "Signal is fine again")
        tell(before.weakA, state.weakA, "Type A card too weak, answers get lost. Move the antenna closer to the card", "Type A card is fine again")
        tell(before.weakB, state.weakB, "Type B card too weak, answers get lost. Move the antenna closer to the card", "Type B card is fine again")
    }

    override fun lost(frames: Long, packets: Long) {
        lostFrames += frames
        lostPackets += packets
        if (frames > 0) model.note("$frames frames lost, the link is too slow", true)
        if (packets > 0) model.note("$packets packets missing", true)
    }

    override fun finished(error: String?) {
        model.finish()
        version++
        file?.close()
        file = null
        platform.captureRunning(false)
        note("Capture ended, ${model.frames} frames" + if (lostFrames + lostPackets > 0) ", $lostFrames frames and $lostPackets packets lost" else "")
        if (error != null) fail(error)
        // nothing came, so there is nothing to keep
        if (model.frames == 0 && title.isNotEmpty()) {
            runCatching { platform.store.delete(title) }
            title = ""
        }
        refreshFiles()
    }

    // ---------------------------------------------------------------- view

    private fun clear(name: String) {
        rows.clear()
        apdus.clear()
        model = CaptureModel(rows, apdus, showCardNumbers = showCardNumbers)
        title = name
        span = null
        selectedFrame = null
        selectedApdu = null
        version++
    }

    /** Back to the start screen. */
    fun closeCapture() {
        if (sniffing) return
        clear("")
        tab = Tab.FRAMES
    }

    fun goToFrame(key: Int) {
        selectedFrame = key
        follow = false
        tab = Tab.FRAMES
        jump++
    }

    fun goToApdu(key: Int) {
        selectedApdu = key
        follow = false
        tab = Tab.APDUS
        jump++
    }

    fun toggleFrame(key: Int) {
        selectedFrame = if (selectedFrame == key) null else key
    }

    fun toggleApdu(key: Int) {
        selectedApdu = if (selectedApdu == key) null else key
    }

    fun goToFramesOf(row: ApduRow) {
        val f = rows.firstOrNull { it is Row.FrameRow && it.frame.number == row.apdu.frames.first } ?: return
        goToFrame(f.key)
    }

    fun showInTimeline(from: Long, to: Long) {
        span = TimeSpan.around(from, to)
        follow = false
        tab = Tab.TIMELINE
    }

    fun chooseCardNumbers(on: Boolean) {
        showCardNumbers = on
        if (!sniffing && title.isNotEmpty()) open(title)
    }

    // ---------------------------------------------------------------- files

    fun refreshFiles() {
        val list = runCatching { platform.store.list() }.getOrDefault(emptyList())
        files.clear()
        files.addAll(list.sortedByDescending { it.modifiedMs })
    }

    fun open(name: String): Job = launch {
        if (sniffing) {
            fail("Stop the capture first")
            return@launch
        }
        val data = platform.store.read(name)
        clear(name)
        follow = false
        model.add(data)
        model.finish()
        version++
        tab = if (tab == Tab.FILES) Tab.FRAMES else tab
    }

    fun delete(name: String): Job = launch {
        platform.store.delete(name)
        refreshFiles()
    }

    fun pickFile(): Job = launch { platform.pick()?.let { importFile(it.name, it.data) } }

    /** A file from elsewhere, received over AirDrop for example. */
    fun importFile(name: String, data: ByteArray) {
        if (Export.frames(data).isEmpty()) return fail("$name is not a trace of a Proxmark")
        val safe = name.substringAfterLast('/').map { if (it.isLetterOrDigit() || it in "._-") it else '_' }.joinToString("")
        var target = if (safe.endsWith(".trace")) safe else "$safe.trace"
        if (files.any { it.name == target }) target = "${platform.store.stamp()}-$target"
        val f = platform.store.create(target)
        f.append(data)
        f.close()
        refreshFiles()
        open(target)
    }

    fun share(name: String, formats: Set<ExportFormat>, sharer: Sharer): Job = launch {
        val trace = platform.store.read(name)
        val base = name.removeSuffix(".trace")
        val files = formats.map { SharedFile("$base.${it.extension}", it.mime, Export.convert(trace, it, base)) }
        openShare = sharer.share(files)
    }

    fun closeShare() {
        openShare?.close?.invoke()
        openShare = null
    }
}
