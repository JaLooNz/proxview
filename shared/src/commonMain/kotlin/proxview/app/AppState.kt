package proxview.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import proxview.core.device.Battery
import proxview.core.device.CaptureListener
import proxview.core.device.DeviceState
import proxview.core.device.SignalState
import proxview.core.device.SnifferClient
import proxview.core.live.ApduRow
import proxview.core.live.CaptureModel
import proxview.core.live.FieldChange
import proxview.core.live.Row
import proxview.core.live.TimeSpan
import proxview.core.live.Timeline
import proxview.core.live.Visit
import proxview.core.log.CaptureFile
import proxview.core.log.Export
import proxview.core.log.ExportFormat
import proxview.core.log.FieldFile
import proxview.core.log.Session
import proxview.core.log.StoredCapture
import proxview.core.log.TransactionSplitter
import proxview.core.share.OpenShare
import proxview.core.share.SharedFile
import proxview.core.share.Sharer
import proxview.core.trace.CardType
import proxview.core.transport.DeviceRef
import proxview.core.transport.LinkKind
import proxview.core.transport.LinkProvider

/** The places of the app. A session keeps the name of the one it was in */
enum class Tab(val label: String) {
    FRAMES("Frames"), CARDS("Cards"), APDUS("APDUs"), TIMELINE("Timeline"), FILES("Recent captures"), LOG("Log"),
    CONNECTION("Connection"), SETTINGS("Settings"),
    ;

    /** A view of the capture that is open, not a place of the app around it */
    val view get() = ordinal <= TIMELINE.ordinal
}

class LogLine(val stamp: String, val text: String, val warning: Boolean)

/**
 * The state behind the user interface, the same on every system. `scope` has to be on the main thread, everything here
 * happens there.
 */
class AppState(val platform: Platform, private val scope: CoroutineScope) : CaptureListener {
    val rows = mutableStateListOf<Row>()
    val apdus = mutableStateListOf<ApduRow>()
    val visits = mutableStateListOf<Visit>()
    var model by mutableStateOf(CaptureModel(rows, apdus, visits = visits))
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
    /** Of the device, null if it has none. During a capture it is the one from before */
    var battery by mutableStateOf<Battery?>(null)
        private set
    private var batteryJob: Job? = null
    var signal by mutableStateOf(SignalState())
        private set
    var lostFrames by mutableStateOf(0L)
        private set
    var lostPackets by mutableStateOf(0L)
        private set
    var felica by mutableStateOf(platform.setting("felica") != "false")
        private set

    /** Older hardware: one type at a time, the frames come after the end */
    var single by mutableStateOf(false)
        private set
    var types by mutableStateOf(emptyList<CardType>())
        private set
    var type by mutableStateOf(CardType.entries.firstOrNull { it.name == platform.setting("type") } ?: CardType.A)
        private set

    /** Starts by itself once connected, and connects again after the link broke */
    var automatic by mutableStateOf(platform.setting("automatic") == "true")
        private set

    /** A file for each transaction, besides the whole capture */
    var cut by mutableStateOf(platform.setting("cut") == "true")
        private set
    var cutPause by mutableStateOf(platform.setting("cutPause")?.toIntOrNull() ?: 1000)
        private set
    var transactions by mutableStateOf(0)
        private set
    var reconnecting by mutableStateOf(false)
        private set
    private var link: Pair<LinkProvider, DeviceRef>? = null

    /** Where to connect again, null when the user ended it */
    private var again: Pair<LinkProvider, DeviceRef>? = null
    private var retry: Job? = null
    private var splitter: TransactionSplitter? = null
    private var part: CaptureFile? = null
    var error by mutableStateOf<String?>(null)
    private var stateJob: Job? = null
    private var fieldTold = false
    private var file: CaptureFile? = null
    private var fieldFile: CaptureFile? = null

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
    var storage by mutableStateOf(platform.storage)
        private set

    /** The note of the session that is open */
    var sessionNote by mutableStateOf("")
        private set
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
        endRetry()
        open(provider, ref)
    }

    private suspend fun open(provider: LinkProvider, ref: DeviceRef) {
        if (client != null) return
        if (!platform.permit(provider.kind)) {
            fail("${provider.kind.label} needs your permission")
            return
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
        link = provider to ref
        single = c.single
        types = c.capabilities?.types.orEmpty()
        if (single && type !in types) types.firstOrNull()?.let { type = it }
        battery = if (single) null else c.battery()
        watchBattery(c)
        if (automatic && c.state.value == DeviceState.READY) begin(c)
    }

    /** Now and then while no capture runs, and right after one. */
    private fun watchBattery(c: SnifferClient) {
        batteryJob?.cancel()
        if (battery == null) return
        batteryJob = scope.launch {
            c.state.collectLatest { state ->
                while (state == DeviceState.READY) {
                    try {
                        c.battery()?.let { battery = it }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // the link is gone, the state tells that
                    }
                    delay(BATTERY_MS)
                }
            }
        }
    }

    /** The link broke, not by the user: try again until it is there or the user has enough. */
    private fun startRetry() {
        val (provider, ref) = again ?: return
        if (!automatic || retry?.isActive == true) return
        reconnecting = true
        note("Connecting again to ${ref.name}")
        retry = scope.launch {
            while (client == null) {
                delay(3000)
                try {
                    open(provider, ref)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // it is not there yet
                    if (client?.state?.value == DeviceState.CLOSED) disconnected()
                }
            }
            reconnecting = false
        }
    }

    private fun endRetry() {
        again = null
        retry?.cancel()
        retry = null
        reconnecting = false
        if (!sniffing) platform.captureRunning(false)
    }

    fun chooseAutomatic(on: Boolean) {
        automatic = on
        platform.putSetting("automatic", on.toString())
        if (!on) endRetry()
    }

    fun chooseCut(on: Boolean, pauseMs: Int = cutPause) {
        cut = on
        cutPause = pauseMs
        platform.putSetting("cut", on.toString())
        platform.putSetting("cutPause", pauseMs.toString())
    }

    private fun disconnected() {
        if ((client != null || device != null) && !reconnecting) note("Disconnected")
        client = null
        device = null
        deviceState = DeviceState.CLOSED
        stateJob?.cancel()
        batteryJob?.cancel()
        battery = null
        startRetry()
    }

    fun disconnect(): Job = launch {
        endRetry()
        client?.close()
    }

    fun chooseFelica(on: Boolean) {
        felica = on
        platform.putSetting("felica", on.toString())
    }

    fun chooseType(t: CardType) {
        type = t
        platform.putSetting("type", t.name)
    }

    fun start(): Job = launch { client?.let { begin(it) } }

    private suspend fun begin(c: SnifferClient) {
        again = link
        val stamp = platform.store.stamp()
        val name = (if (!single) "hf" else if (type == CardType.B) ROUGH else "pm3-${type.short.lowercase()}") + "-$stamp.trace"
        clear(name)
        file = try {
            platform.store.create(name)
        } catch (e: Exception) {
            // an SD card that is gone, for example. The capture matters more
            if (!platform.storage.onDevice) throw e
            platform.useDeviceFolder(false)
            storage = platform.storage
            note("The device folder cannot be written, the capture goes to the app folder: ${e.message}", true)
            platform.store.create(name)
        }
        splitter = if (cut) TransactionSplitter(cutPause) else null
        fieldTold = false
        lostFrames = 0
        lostPackets = 0
        signal = SignalState()
        follow = true
        platform.captureRunning(true)
        note("Capture $name started")
        c.start(felica, this, type)
    }

    fun stop(): Job = launch {
        endRetry()
        client?.stop()
    }

    override fun records(records: ByteArray) {
        // the file first
        try {
            file?.append(records)
        } catch (e: Exception) {
            file = null
            model.note("The file cannot be written any more: ${e.message}", true)
        }
        model.add(records)
        splitter?.let { s ->
            try {
                // the time of day next to the number: hf-20260101-120000-001-120342.trace
                write(s.add(records)) { "${title.removeSuffix(".trace")}-${number(it)}-${platform.store.stamp().substringAfter('-')}.trace" }
            } catch (e: Exception) {
                splitter = null
                model.note("The transactions cannot be written any more: ${e.message}", true)
            }
        }
        version++
    }

    private fun number(n: Int) = n.toString().padStart(3, '0')

    private fun write(events: List<TransactionSplitter.Event>, name: (Int) -> String) {
        for (e in events) when (e) {
            is TransactionSplitter.Event.Begin -> {
                part = platform.store.create(name(e.number))
                transactions = e.number
            }
            is TransactionSplitter.Event.Data -> part?.append(e.records)
            is TransactionSplitter.Event.End -> {
                part?.close()
                part?.name?.let { partField(it, e.start) }
                note("Transaction ${e.number}: ${part?.name}, ${e.frames} frames, ${Timeline.length((e.end - e.start).toDouble())}")
                part = null
            }
        }
    }

    private fun partField(name: String, start: Long) {
        if (model.field.isEmpty()) return
        // a while after it as well: when the field went
        val end = if (sniffing) null else model.visits.firstOrNull { it.start > start }?.start
        val changes = FieldFile.part(model.field, start, end)
        if (changes.isNotEmpty()) runCatching { write(FieldFile.nameFor(name), FieldFile.write(changes)) }
    }

    /** The capture that is open, afterwards. */
    fun cutNow(): Job = launch {
        if (sniffing || title.isEmpty()) return@launch
        val stored = platform.store.read(title)
        val s = TransactionSplitter(cutPause)
        val base = title.substringBeforeLast('.')
        transactions = 0
        write(s.add(Session.read(stored)?.trace ?: stored) + listOfNotNull(s.finish())) { "$base-${number(it)}.trace" }
        refreshFiles()
        if (transactions == 0) fail("No card answered in this capture") else tab = Tab.FILES
    }

    override fun message(text: String) = note(text)

    override fun field(changes: List<FieldChange>) {
        val all = model.addField(changes)
        version++
        if (file == null && fieldFile == null) return
        try {
            val f = fieldFile ?: platform.store.create(FieldFile.nameFor(title)).also { fieldFile = it }
            f.append(FieldFile.write(all))
        } catch (e: Exception) {
            // said once, the frames matter more
            if (fieldTold) return
            fieldTold = true
            model.note("The RF field cannot be saved: ${e.message}", true)
        }
    }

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
        // the firmware may have turned out to have no combined sniffer
        client?.let { c ->
            single = c.single
            types = c.capabilities?.types.orEmpty()
            if (single && type !in types) types.firstOrNull()?.let { type = it }
        }
        model.finish()
        version++
        file?.close()
        file = null
        fieldFile?.close()
        fieldFile = null
        splitter?.finish()?.let { write(listOf(it)) { "" } }
        splitter = null
        // nobody has to press a button when it goes on by itself, and Android must not end the app meanwhile
        val goesOn = automatic && again != null && client?.state?.value != DeviceState.READY
        if (!goesOn) platform.captureRunning(false)
        note("Capture ended, ${model.frames} frames" + if (lostFrames + lostPackets > 0) ", $lostFrames frames and $lostPackets packets lost" else "")
        if (error != null) if (goesOn) note(error, true) else fail(error)
        // nothing came, so there is nothing to keep
        if (model.frames == 0 && title.isNotEmpty()) {
            remove(title)
            title = ""
        }
        refreshFiles()
    }

    // ---------------------------------------------------------------- view

    private fun clear(name: String) {
        rows.clear()
        apdus.clear()
        visits.clear()
        model = CaptureModel(rows, apdus, visits = visits, showCardNumbers = showCardNumbers, exact = !name.startsWith(ROUGH))
        title = name
        sessionNote = ""
        transactions = 0
        span = null
        selectedFrame = null
        selectedApdu = null
        version++
    }

    /** File, New capture: a capture of its own, the one that is open stays saved as it is */
    fun newCapture() {
        if (sniffing) return
        when {
            // a new recording at once: what was open is in its file already
            deviceState == DeviceState.READY -> {
                tab = Tab.FRAMES
                start()
            }
            // the link is on its way, Start comes with it
            client != null -> {}
            // nothing to record with yet: the links
            else -> {
                closeCapture()
                tab = Tab.CONNECTION
            }
        }
    }

    /** File, Save: the session under the name of what is open, `hf-1.trace` becomes `hf-1.pvsession` */
    fun save(): Job = saveSession(title.substringBeforeLast('.'), sessionNote)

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

    /** Like `goToApdu`, and the timeline goes there as well. */
    fun showApdu(key: Int) {
        apdus.firstOrNull { it.key == key }?.let { focus(it.apdu.start, it.apdu.end) }
        goToApdu(key)
    }

    /** A tap in the list opens a row, and the timeline goes there as well. */
    fun toggleFrame(key: Int) {
        selectedFrame = if (selectedFrame == key) null else key
        if (selectedFrame != null) (rows.firstOrNull { it.key == key } as? Row.FrameRow)?.let { focus(it.frame.start, it.frame.end) }
    }

    fun toggleApdu(key: Int) {
        selectedApdu = if (selectedApdu == key) null else key
        if (selectedApdu != null) apdus.firstOrNull { it.key == key }?.let { focus(it.apdu.start, it.apdu.end) }
    }

    /** Brings a time to the middle of the timeline. The zoom stays unless it does not fit. */
    private fun focus(from: Long, to: Long) {
        val needed = (to - from) * 1.2
        val length = maxOf(span?.length ?: maxOf(needed * 4, 20_000 * TimeSpan.PERIODS_PER_US), needed)
        val middle = (from + to) / 2.0
        follow = false
        span = TimeSpan(middle - length / 2, middle + length / 2)
    }

    /** Its first frame, or its first APDU. */
    fun goToFramesOf(v: Visit) {
        rows.firstOrNull { it is Row.FrameRow && it.frame.start >= v.start }?.let { goToFrame(it.key) }
    }

    fun goToApdusOf(v: Visit) {
        span = TimeSpan.around(v.start, v.end)
        apdus.firstOrNull { it.apdu.start >= v.start }?.let { goToApdu(it.key) }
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
        if (!sniffing && title.isNotEmpty()) open(title, keep = true)
    }

    // ---------------------------------------------------------------- files

    fun refreshFiles() {
        val list = runCatching { platform.store.list() }.getOrDefault(emptyList())
        files.clear()
        files.addAll(list.filter { !it.name.endsWith(".${FieldFile.EXTENSION}") }.sortedByDescending { it.modifiedMs })
    }

    /** `keep`: the same one again, everything stays where it is */
    fun open(name: String, keep: Boolean = false): Job = launch {
        if (sniffing) {
            fail("Stop the capture first")
            return@launch
        }
        val data = platform.store.read(name)
        val session = Session.read(data)
        if (session == null && Session.isSession(data)) {
            fail("$name is damaged or of a newer version")
            return@launch
        }
        val field = session?.field ?: fieldOf(name)
        val place = if (keep) Place() else null
        clear(name)
        follow = false
        lostFrames = session?.lostFrames ?: 0
        lostPackets = session?.lostPackets ?: 0
        model.loadField(field)
        model.add(session?.trace ?: data)
        model.finish()
        version++
        if (model.foreign) note("$name does not look like ISO/IEC 14443 or FeliCa: probably a recording of another kind of card", true)
        tab = if (tab.view) tab else Tab.FRAMES
        if (place != null) place.restore() else if (session != null) restore(session)
    }

    /** Where the user is in a capture. */
    private inner class Place {
        private val frame = rows.indexOfFirst { it.key == selectedFrame }
        private val apdu = apdus.indexOfFirst { it.key == selectedApdu }
        private val shown = span
        private val text = sessionNote
        private val parts = transactions
        private val lost = lostFrames to lostPackets

        fun restore() {
            selectedFrame = rows.getOrNull(frame)?.key
            selectedApdu = apdus.getOrNull(apdu)?.key
            span = shown
            sessionNote = text
            transactions = parts
            lostFrames = lost.first
            lostPackets = lost.second
            jump++
        }
    }

    private fun restore(s: Session) {
        sessionNote = s.note
        s.span?.let { span = TimeSpan(it.first, it.second) }
        s.frame?.let { n -> selectedFrame = rows.firstOrNull { it is Row.FrameRow && it.frame.number == n }?.key }
        s.apdu?.let { selectedApdu = apdus.getOrNull(it)?.key }
        Tab.entries.firstOrNull { it.name == s.tab }?.let { tab = it }
        if (s.log.isNotEmpty()) {
            note("Log of the session $title:")
            log += s.log.map { LogLine(it.stamp, it.text, it.warning) }
        }
        jump++
    }

    /** The capture that is open, with a note, the place in it and the log. */
    fun saveSession(name: String, text: String): Job = launch {
        val from = title
        if (sniffing || from.isEmpty()) return@launch
        val stored = platform.store.read(from)
        val old = Session.read(stored)
        val s = Session(
            trace = old?.trace ?: stored,
            capture = old?.capture ?: from,
            note = text,
            tab = if (tab.view) tab.name else "",
            span = span?.let { it.from to it.to },
            frame = (rows.firstOrNull { it.key == selectedFrame } as? Row.FrameRow)?.frame?.number,
            apdu = apdus.indexOfFirst { it.key == selectedApdu }.takeIf { it >= 0 },
            lostFrames = lostFrames,
            lostPackets = lostPackets,
            log = old?.log ?: log.map { Session.Line(it.stamp, it.text, it.warning) },
            field = model.field.toList(),
        )
        val target = safe(name.removeSuffix(".${Session.EXTENSION}").trim()).ifEmpty { "session" } + ".${Session.EXTENSION}"
        if (target != from && files.any { it.name == target }) {
            fail("There is a session $target already. Take another name")
            return@launch
        }
        write(target, s.write())
        title = target
        sessionNote = text
        note("Session $target saved")
        refreshFiles()
    }

    private fun write(name: String, data: ByteArray) {
        val f = platform.store.create(name)
        try {
            f.append(data)
        } finally {
            f.close()
        }
    }

    private fun safe(s: String) = s.map { if (it.isLetterOrDigit() || it in "._- ") it else '_' }.joinToString("")

    // ---------------------------------------------------------------- folder

    fun chooseFolder(): Job = launch {
        if (sniffing) return@launch
        if (platform.chooseFolder()) folderChanged()
    }

    fun useDeviceFolder(on: Boolean): Job = launch {
        if (sniffing) return@launch
        if (on && storage.deviceFolder == null) {
            if (!platform.chooseFolder()) return@launch
        } else {
            platform.useDeviceFolder(on)
        }
        folderChanged()
    }

    private fun folderChanged() {
        storage = platform.storage
        // what is open belongs to the other folder
        clear("")
        refreshFiles()
        note("Captures go to " + if (storage.onDevice) "the device folder ${storage.deviceFolder}" else "the app folder")
    }

    fun delete(name: String): Job = launch {
        platform.store.delete(name)
        if (!name.endsWith(Session.EXTENSION)) runCatching { platform.store.delete(FieldFile.nameFor(name)) }
        refreshFiles()
    }

    private fun remove(capture: String) {
        runCatching { platform.store.delete(capture) }
        runCatching { platform.store.delete(FieldFile.nameFor(capture)) }
    }

    private fun fieldOf(capture: String) = runCatching { FieldFile.read(platform.store.read(FieldFile.nameFor(capture))) }.getOrDefault(emptyList())

    fun pickFile(): Job = launch { platform.pick()?.let { importFile(it.name, it.data) } }

    /** A file from elsewhere, received over AirDrop for example. */
    fun importFile(name: String, data: ByteArray) {
        val extension = if (Session.read(data) != null) Session.EXTENSION else "trace"
        if (extension == "trace" && Export.frames(data).isEmpty()) return fail("$name is not a trace of a Proxmark or a session")
        val safe = safe(name.substringAfterLast('/'))
        var target = if (safe.endsWith(".$extension")) safe else "$safe.$extension"
        if (files.any { it.name == target }) target = "${platform.store.stamp()}-$target"
        write(target, data)
        refreshFiles()
        open(target)
    }

    fun share(name: String, formats: Set<ExportFormat>, sharer: Sharer): Job = launch {
        val stored = platform.store.read(name)
        val trace = Session.read(stored)?.trace ?: stored
        val base = name.substringBeforeLast('.')
        val field = Session.read(stored)?.field ?: fieldOf(name)
        val files = formats.map { SharedFile("$base.${it.extension}", it.mime, if (it == ExportFormat.SESSION) (if (Session.isSession(stored)) stored else Session(trace, capture = name, field = field).write()) else Export.convert(trace, it, base, field, !name.startsWith(ROUGH))) }
        openShare = sharer.share(files)
    }

    fun closeShare() {
        openShare?.close?.invoke()
        openShare = null
    }
}

/** Begins the names of captures whose times are estimates: type B of older hardware. Files have no other place for it */
private const val ROUGH = "pm3-b"
private const val BATTERY_MS = 30_000L
